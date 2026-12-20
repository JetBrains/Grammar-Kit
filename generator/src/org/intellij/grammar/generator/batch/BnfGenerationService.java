/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.generator.batch;

import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.util.Ref;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.util.concurrency.annotations.RequiresWriteLock;
import org.intellij.grammar.BnfPaths;
import org.intellij.grammar.BnfPathsResolution;
import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.generator.*;
import org.intellij.grammar.psi.BnfAttributes;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

import static org.intellij.grammar.psi.BnfAttributes.getRootAttribute;

/**
 * Core generation logic: context preparation and the per-grammar generation loop.
 *
 * <p>This class has no dependency on IDE progress/task infrastructure. Threading, progress
 * reporting, and notifications are the caller's responsibility; generation events are delivered
 * through a {@link GenerationListener}.
 */
public class BnfGenerationService {

  public static @NotNull BatchGenerationResult generateInBatch(@NotNull BatchGenerationContext context,
                                                               @NotNull GenerationListener listener) {
    var result = BatchGenerationResult.empty(context.project(), context.bnfFiles());
    int total = context.bnfFiles().size();

    for (int i = 0; i < total; i++) {
      VirtualFile file = context.bnfFiles().get(i);
      listener.onGrammarStarted(file, i, total);

      try {
        SingleGrammarGenerationReport singleResult = generateGrammar(file, context);
        if (singleResult.targetNotFound()) {
          break;
        }
        result = result.append(singleResult);
        listener.onGrammarGenerated(file, singleResult);
      }
      catch (ProcessCanceledException ignored) {
      }
      catch (Exception ex) {
        listener.onGenerationFailed(file, ex);
      }
    }
    return result;
  }

  public static @NotNull SingleGrammarGenerationReport generateGrammar(@NotNull VirtualFile bnfVirtualFile,
                                                                       @NotNull BatchGenerationContext context) throws Exception {
    String sourcePath = bnfVirtualFile.isInLocalFileSystem()
                        ? FileUtil.toSystemDependentName(FileUtil.toCanonicalPath(bnfVirtualFile.getParent().getPath()))
                        : "";
    VirtualFile target = context.rootMap().get(bnfVirtualFile);
    if (target == null) {
      return SingleGrammarGenerationReport.notFound();
    }
    // Every output folder (parser, PSI, IElement-type holder, syntax-type holder, converter factory)
    // is registered in `targets` so the IDE refreshes each of them after generation.
    List<VirtualFile> targets = new ArrayList<>();
    File genDir = collectTarget(target, targets);
    collectOptionalTarget(context.psiRootMap().get(bnfVirtualFile), targets);
    collectOptionalTarget(context.elementTypeHolderRootMap().get(bnfVirtualFile), targets);
    collectOptionalTarget(context.syntaxElementTypeHolderRootMap().get(bnfVirtualFile), targets);
    collectOptionalTarget(context.converterFactoryRootMap().get(bnfVirtualFile), targets);

    // Each output folder strips its own package prefix: the PSI may go to a source root whose
    // prefix differs from the one of the parser root.
    String parserPackagePrefix = StringUtil.notNullize(context.packageMap().get(target));
    Map<Path, String> packagePrefixes = new HashMap<>();
    for (VirtualFile dir : targets) {
      String prefix = context.packageMap().get(dir);
      if (prefix != null) packagePrefixes.put(Path.of(dir.getPath()), prefix);
    }
    Function<String, String> packagePrefixOf = dir -> packagePrefixes.getOrDefault(Path.of(dir), parserPackagePrefix);
    List<File> files = new ArrayList<>();
    Ref<Exception> exRef = Ref.create();
    long time = System.currentTimeMillis();
    DumbService.getInstance(context.project()).runReadActionInSmartMode(() -> {
      if (!bnfVirtualFile.isValid()) return;
      PsiManager psiManager = PsiManager.getInstance(context.project());
      PsiFile bnfPsiFile = psiManager.findFile(bnfVirtualFile);
      if (!(bnfPsiFile instanceof BnfFile)) return;
      try {
        Generator generator = createGenerator((BnfFile)bnfPsiFile, sourcePath, packagePrefixOf, files);
        String deprecationWarning = psiOutputPathDeprecationWarning((BnfFile)bnfPsiFile);
        if (deprecationWarning != null) generator.addWarning(deprecationWarning);
        generator.generate();
      }
      catch (Exception ex) {
        exRef.set(ex);
      }
    });

    if (!exRef.isNull()) throw exRef.get();
    long millis = System.currentTimeMillis() - time;
    String duration = millis < 1000 ? null : StringUtil.formatDuration(millis);
    long bytesWritten = files.stream().mapToLong(File::length).sum();
    return new SingleGrammarGenerationReport(false, targets, files, bytesWritten, duration, genDir);
  }

  /**
   * Returns the warning for a grammar that still sets the deprecated {@code psiOutputPath}, or
   * {@code null} when it does not. The text says whether the value is honored: only in Kotlin
   * (syntax-api) mode and only while {@code psiOutputDir} is unset.
   */
  public static @Nullable String psiOutputPathDeprecationWarning(@NotNull BnfFile bnfFile) {
    String value = getRootAttribute(bnfFile, KnownAttribute.PSI_OUTPUT_PATH);
    if (StringUtil.isEmpty(value)) return null;
    String status = StringUtil.isNotEmpty(getRootAttribute(bnfFile, KnownAttribute.PSI_OUTPUT_DIR)) ? "ignored because psiOutputDir is set" :
                    BnfAttributes.useSyntaxApi(bnfFile) ? "resolved relative to the content root" :
                    "ignored in Java mode";
    return bnfFile.getName() + ": psiOutputPath is deprecated (" + status + "); " +
           "use psiOutputDir, which is relative to the grammar file's folder";
  }

  /**
   * Returns the on-disk {@link File} for {@code vf} and registers it in {@code targetsCollector}
   * (deduped) so the IDE refreshes that directory after generation.
   */
  private static @NotNull File collectTarget(@NotNull VirtualFile vf, @NotNull List<VirtualFile> targetsCollector) {
    if (!targetsCollector.contains(vf)) targetsCollector.add(vf);
    return new File(VfsUtilCore.virtualToIoFile(vf).getAbsolutePath());
  }

  /** Nullable variant: returns {@code null} when {@code vf} is null, otherwise delegates to {@link #collectTarget}. */
  private static @Nullable File collectOptionalTarget(@Nullable VirtualFile vf, @NotNull List<VirtualFile> targetsCollector) {
    return vf == null ? null : collectTarget(vf, targetsCollector);
  }

  public static @NotNull Generator createGenerator(@NotNull BnfFile bnfFile,
                                                   @NotNull String sourcePath,
                                                   @NotNull String packagePrefix,
                                                   @NotNull List<? super File> files) {
    return createGenerator(bnfFile, sourcePath, dir -> packagePrefix, files);
  }

  /** @param packagePrefixes the package prefix of each output folder, by the folder path */
  public static @NotNull Generator createGenerator(@NotNull BnfFile bnfFile,
                                                   @NotNull String sourcePath,
                                                   @NotNull Function<? super String, String> packagePrefixes,
                                                   @NotNull List<? super File> files) {
    OutputOpener opener = (className, fileToOpen, myBnfFile) -> {
      files.add(fileToOpen);
      return OutputOpener.DEFAULT.openOutput(className, fileToOpen, myBnfFile);
    };
    BnfPathsResolution paths = BnfPaths.resolve(bnfFile);
    if (BnfAttributes.useSyntaxApi(bnfFile)) {
      return new KotlinParserGenerator(bnfFile, sourcePath, packagePrefixes, opener, paths);
    }
    else {
      return new JavaParserGenerator(bnfFile, sourcePath, packagePrefixes, opener, paths);
    }
  }

  @RequiresWriteLock
  public static @NotNull BatchGenerationContext prepareGenerationContext(@NotNull Project project, @NotNull List<VirtualFile> bnfFiles) {
    PackageIndex packageIndex = PackageIndex.getInstance(project);

    Map<VirtualFile, VirtualFile> rootMap = new LinkedHashMap<>();
    Map<VirtualFile, VirtualFile> psiRootMap = new LinkedHashMap<>();
    Map<VirtualFile, VirtualFile> etHolderMap = new LinkedHashMap<>();
    Map<VirtualFile, VirtualFile> syntaxHolderMap = new LinkedHashMap<>();
    Map<VirtualFile, VirtualFile> converterMap = new LinkedHashMap<>();
    Map<VirtualFile, String> packageMap = new LinkedHashMap<>();

    for (VirtualFile file : bnfFiles) {
      if (!file.isValid()) continue;

      PsiFile bnfFile = PsiManager.getInstance(project).findFile(file);
      if (!(bnfFile instanceof BnfFile bnf)) continue;

      // The cached resolution already applies the parser-class-package fallback, so
      // path(PARSER_OUTPUT_PATH) is non-null whenever the legacy code would have
      // produced a parser target. The only thing left is to materialize each Path
      // as a VirtualFile, creating the directory if it doesn't yet exist on disk.
      BnfPathsResolution paths = BnfPaths.resolve(bnf);
      Path parserPath = paths.path(KnownAttribute.PARSER_OUTPUT_PATH);
      if (parserPath == null) {
        FileGeneratorUtil.fail(project, file, "Unable to guess target source root");
        throw new ProcessCanceledException();
      }
      VirtualFile target             = ensureDirectory(project, file, parserPath);
      VirtualFile psiTarget          = ensureDirectory(project, file, paths.path(KnownAttribute.PSI_OUTPUT_DIR));
      VirtualFile etHolderTarget     = ensureDirectory(project, file, paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
      VirtualFile syntaxHolderTarget = ensureDirectory(project, file, paths.path(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
      VirtualFile converterTarget    = ensureDirectory(project, file, paths.path(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH));

      rootMap.put(file, target);
      psiRootMap.put(file, psiTarget);
      etHolderMap.put(file, etHolderTarget);
      syntaxHolderMap.put(file, syntaxHolderTarget);
      converterMap.put(file, converterTarget);
      for (VirtualFile dir : Arrays.asList(target, psiTarget, etHolderTarget, syntaxHolderTarget, converterTarget)) {
        if (dir != null) packageMap.put(dir, StringUtil.notNullize(packageIndex.getPackageNameByDirectory(dir)));
      }
    }
    return new BatchGenerationContext(project, bnfFiles, rootMap, psiRootMap,
                                      etHolderMap, syntaxHolderMap, converterMap, packageMap);
  }

  /**
   * Creates the output folder {@code absolutePath} if it is missing; {@code null} for an unset
   * folder. When the folder cannot be created, shows an error for {@code bnfFile} and cancels
   * generation, as {@link FileGeneratorUtil#getTargetDirectoryFor} does.
   */
  private static @Nullable VirtualFile ensureDirectory(@NotNull Project project,
                                                       @NotNull VirtualFile bnfFile,
                                                       @Nullable Path absolutePath) {
    if (absolutePath == null) return null;
    VirtualFile directory;
    try {
      directory = com.intellij.openapi.vfs.VfsUtil.createDirectoryIfMissing(absolutePath.toString());
    }
    catch (IOException ex) {
      FileGeneratorUtil.fail(project, bnfFile, "Cannot create directory " + absolutePath + ": " + ex.getMessage());
      throw new ProcessCanceledException(ex);
    }
    if (directory == null || !directory.isDirectory()) {
      FileGeneratorUtil.fail(project, bnfFile, "Cannot create directory " + absolutePath);
      throw new ProcessCanceledException();
    }
    return directory;
  }

}
