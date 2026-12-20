/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.ProjectScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.util.ArrayUtil;
import com.intellij.util.containers.ContainerUtil;
import org.intellij.grammar.KnownAttribute.ListValue;
import org.intellij.grammar.config.Options;
import org.intellij.grammar.psi.BnfAttributes;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.intellij.grammar.psi.BnfAttributes.getRootAttribute;

/**
 * Single source of truth for the path BNF attributes ({@code inputPath}, {@code psiInputPath},
 * {@code parserOutputPath}, {@code psiOutputDir} and the element-type {@code *OutputPath} ones):
 * the set of every path attribute, the FQN-attribute ↔ path-attribute pairings, and the
 * BNF-file-parent-relative resolution rules used by every consumer (the IDE's
 * {@code PsiHelperFactory}, the build-time {@code BnfGenerationService}, and the inlay-hints
 * provider).
 *
 * <p>Path values are resolved relative to the BNF file's parent directory. The one exception is
 * the deprecated {@code psiOutputPath}, which is not a member of {@link #ALL}: {@link #resolve}
 * honors it in Kotlin mode only, relative to the content root, as the step of
 * {@code psiOutputDir} when that is unset.
 *
 * <p>The input attributes ({@link KnownAttribute#INPUT_PATH}, {@link KnownAttribute#PSI_INPUT_PATH})
 * are multi-valued: the grammar may declare one folder or a list of folders
 * ({@code psiInputPath=["../psi" "../shared"]}), and the lookup scope is their union. Every other
 * path attribute is single-valued. The resolution stores all values as a {@link List} of
 * {@link Path}; single-valued attributes carry a one-element list.
 */
public final class BnfPaths {
  private BnfPaths() {
  }

  /** Output-path attributes, in declaration order. Each one represents a directory the
   * generator writes to and that callers (CLI, batch service) may need to materialize on disk. */
  public static final List<KnownAttribute<String>> OUTPUTS = List.of(
    KnownAttribute.PARSER_OUTPUT_PATH,
    KnownAttribute.PSI_OUTPUT_DIR,
    KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH,
    KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH,
    KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH);

  /** Multi-valued input-path attributes, in declaration order. */
  public static final List<KnownAttribute<ListValue>> INPUTS = List.of(
    KnownAttribute.INPUT_PATH,
    KnownAttribute.PSI_INPUT_PATH);

  /** Every path-valued attribute (input + output), in declaration order. */
  public static final List<KnownAttribute<?>> ALL = ContainerUtil.concat(INPUTS, OUTPUTS);

  /**
   * FQN-attribute → its corresponding {@code *InputPath} sibling. {@code parserUtilClass} has
   * no specific input override and falls through to the global {@code inputPath}.
   */
  public static final Map<KnownAttribute<?>, KnownAttribute<ListValue>> INPUT_FOR = Map.of(
    KnownAttribute.PSI_IMPL_UTIL_CLASS,  KnownAttribute.PSI_INPUT_PATH,
    KnownAttribute.MIXIN,                KnownAttribute.PSI_INPUT_PATH,
    KnownAttribute.EXTENDS,              KnownAttribute.PSI_INPUT_PATH,
    KnownAttribute.STUB_CLASS,           KnownAttribute.PSI_INPUT_PATH,
    KnownAttribute.IMPLEMENTS,           KnownAttribute.PSI_INPUT_PATH);

  /** FQN-attribute → its corresponding {@code *OutputPath} sibling. */
  public static final Map<KnownAttribute<?>, KnownAttribute<String>> OUTPUT_FOR = Map.ofEntries(
    Map.entry(KnownAttribute.PARSER_CLASS,                         KnownAttribute.PARSER_OUTPUT_PATH),
    Map.entry(KnownAttribute.ELEMENT_TYPE_HOLDER_CLASS,            KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH),
    Map.entry(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_CLASS,     KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH),
    Map.entry(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_CLASS, KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH),
    Map.entry(KnownAttribute.PSI_PACKAGE,                          KnownAttribute.PSI_OUTPUT_DIR),
    Map.entry(KnownAttribute.PSI_IMPL_PACKAGE,                     KnownAttribute.PSI_OUTPUT_DIR));

  private static final Map<String, KnownAttribute<?>> BY_NAME = buildByName();

  private static Map<String, KnownAttribute<?>> buildByName() {
    Map<String, KnownAttribute<?>> map = new LinkedHashMap<>();
    for (KnownAttribute<?> a : ALL) map.put(a.getName(), a);
    return Map.copyOf(map);
  }

  /** Looks up a path attribute by its BNF-source name; null when {@code name} is not a path attribute. */
  public static @Nullable KnownAttribute<?> pathAttributeByName(@Nullable String name) {
    return name == null ? null : BY_NAME.get(name);
  }

  /**
   * Resolves {@code relativePath} on disk against the BNF file's parent directory. Pure path
   * arithmetic; does not touch the VFS or create any directories.
   */
  public static @Nullable Path resolveOnDisk(@NotNull BnfFile bnfFile, @NotNull String relativePath) {
    VirtualFile bnfVf = bnfFile.getOriginalFile().getVirtualFile();
    if (bnfVf == null) return null;
    VirtualFile parent = bnfVf.getParent();
    if (parent == null) return null;
    try {
      return Paths.get(parent.getPath()).resolve(relativePath).normalize();
    }
    catch (InvalidPathException e) {
      return null;
    }
  }

  /**
   * Returns the cached {@link BnfPathsResolution} for {@code bnfFile}: every path attribute
   * resolved against the BNF file's parent, with the parser-class-package fallback for
   * {@code parserOutputPath} and the full output-path cascade applied.
   *
   * <p>Cached via {@link CachedValuesManager}, invalidated by
   * {@link PsiModificationTracker#MODIFICATION_COUNT}. Read-only — never creates directories.
   */
  public static @NotNull BnfPathsResolution resolve(@NotNull BnfFile bnfFile) {
    return CachedValuesManager.getCachedValue(bnfFile, () -> CachedValueProvider.Result.create(
      compute(bnfFile),
      PsiModificationTracker.MODIFICATION_COUNT));
  }

  /**
   * Builds a {@link BnfPathsResolution} from a partial map of explicit path values, applying
   * the same input/output cascade used for real BNF files (see {@link #applyCascade}). Use
   * this from build-time/CLI/test entry points that have already resolved paths from non-PSI
   * sources (e.g. command-line flags).
   */
  public static @NotNull BnfPathsResolution resolveExplicit(@NotNull Map<KnownAttribute<?>, List<Path>> explicit) {
    return new BnfPathsResolution(applyCascade(explicit));
  }

  /**
   * CLI variant of {@link #resolveExplicit(Map)} that also seeds a default for
   * {@link KnownAttribute#INPUT_PATH}: when neither the CLI nor the grammar provided one, it
   * defaults to {@code bnfParent}. Mirrors the default applied by {@link #compute} for IDE
   * editing contexts so headless runs and IDE views agree on the input scope.
   */
  public static @NotNull BnfPathsResolution resolveExplicit(@NotNull Map<KnownAttribute<?>, List<Path>> explicit,
                                                            @NotNull Path bnfParent) {
    Map<KnownAttribute<?>, List<Path>> seeded = new HashMap<>(explicit);
    seeded.putIfAbsent(KnownAttribute.INPUT_PATH, List.of(bnfParent));
    return new BnfPathsResolution(applyCascade(seeded));
  }

  private static @NotNull BnfPathsResolution compute(@NotNull BnfFile bnfFile) {
    VirtualFile bnfVf = bnfFile.getOriginalFile().getVirtualFile();
    VirtualFile bnfParent = bnfVf == null ? null : bnfVf.getParent();
    if (bnfParent == null) {
      return BnfPathsResolution.EMPTY;
    }

    Path parentPath;
    try {
      parentPath = Paths.get(bnfParent.getPath());
    }
    catch (InvalidPathException e) {
      return BnfPathsResolution.EMPTY;
    }

    Map<KnownAttribute<?>, List<Path>> resolved = collectExplicitPaths(bnfFile, parentPath);

    // parserOutputPath fallback: derive from parserClass package via read-only inference.
    if (!resolved.containsKey(KnownAttribute.PARSER_OUTPUT_PATH)) {
      Path inferred = findParserPathInProject(bnfFile, bnfVf);
      if (inferred != null) resolved.put(KnownAttribute.PARSER_OUTPUT_PATH, List.of(inferred));
    }

    // Deprecated psiOutputPath: honored only in Kotlin (syntax-api) mode and only when psiOutputDir
    // is unset, relative to the BNF file's content root as before psiOutputDir existed.
    if (!resolved.containsKey(KnownAttribute.PSI_OUTPUT_DIR) && BnfAttributes.useSyntaxApi(bnfFile)) {
      Path legacyPsi = resolveLegacyPsiOutputPath(bnfFile, bnfVf);
      if (legacyPsi != null) resolved.put(KnownAttribute.PSI_OUTPUT_DIR, List.of(legacyPsi));
    }

    // inputPath default: when unset, classes referenced in mixin/util attributes are looked up
    // next to the BNF file. Symmetric to the parserOutputPath inference above.
    resolved.putIfAbsent(KnownAttribute.INPUT_PATH, List.of(parentPath));

    Map<KnownAttribute<?>, List<Path>> effectivePaths = applyCascade(resolved);
    return new BnfPathsResolution(effectivePaths);
  }

  /**
   * Resolves the deprecated {@code psiOutputPath} the way the IDE did before {@code psiOutputDir}:
   * relative to the content root of the BNF file, plus the {@link Options#GEN_DIR} folder when the
   * target is not in a source root. Read-only, so a target that does not exist yet is judged by
   * its closest existing ancestor. Returns {@code null} when the attribute is unset or the BNF
   * file has no content root.
   */
  private static @Nullable Path resolveLegacyPsiOutputPath(@NotNull BnfFile bnfFile, @NotNull VirtualFile bnfVf) {
    String value = getRootAttribute(bnfFile, KnownAttribute.PSI_OUTPUT_PATH);
    if (StringUtil.isEmpty(value)) return null;
    ProjectFileIndex fileIndex = ProjectFileIndex.getInstance(bnfFile.getProject());
    VirtualFile contentRoot = fileIndex.getContentRootForFile(bnfVf);
    if (contentRoot == null) return null;
    Path target;
    try {
      target = Paths.get(contentRoot.getPath()).resolve(value).normalize();
    }
    catch (InvalidPathException e) {
      return null;
    }
    VirtualFile existing = null;
    for (Path p = target; p != null && existing == null; p = p.getParent()) {
      existing = LocalFileSystem.getInstance().findFileByNioFile(p);
    }
    boolean inSource = existing != null && fileIndex.isInSourceContent(existing);
    return inSource ? target : target.resolve(Options.GEN_DIR.get());
  }

  /**
   * Reads every {@link #ALL} path attribute from {@code bnfFile} and resolves each non-empty
   * value relative to {@code bnfParent}. Pure path arithmetic — does not touch the VFS or
   * create any directories. Returns a fresh mutable map so callers can layer their own
   * fallbacks (e.g. a CLI {@code <output-dir>} default for {@code parserOutputPath}) before
   * passing the result to {@link #resolveExplicit}.
   *
   * <p>Single-valued attributes yield a one-element list; the multi-valued {@link #INPUTS} yield
   * one entry per declared folder, in declaration order, whether the grammar gives a single
   * string or a list.
   */
  public static @NotNull Map<KnownAttribute<?>, List<Path>> collectExplicitPaths(
    @NotNull BnfFile bnfFile, @NotNull Path bnfParent) {
    Map<KnownAttribute<?>, List<Path>> resolved = new HashMap<>();
    for (KnownAttribute<ListValue> attr : INPUTS) {
      List<Path> paths = new ArrayList<>();
      for (String value : getRootAttribute(bnfFile, attr).asStrings()) {
        Path p = tryResolve(bnfParent, value);
        if (p != null && !paths.contains(p)) paths.add(p);
      }
      if (!paths.isEmpty()) resolved.put(attr, List.copyOf(paths));
    }
    for (KnownAttribute<String> attr : OUTPUTS) {
      Path p = tryResolve(bnfParent, getRootAttribute(bnfFile, attr));
      if (p != null) resolved.put(attr, List.of(p));
    }
    return resolved;
  }

  private static @Nullable Path tryResolve(@NotNull Path bnfParent, @Nullable String value) {
    if (StringUtil.isEmpty(value)) return null;
    try {
      return bnfParent.resolve(value).normalize();
    }
    catch (InvalidPathException ignored) {
      return null;
    }
  }

  /**
   * Bakes both the input- and output-path fallback chains into {@code explicit}, in one pass,
   * so direct lookups via {@link BnfPathsResolution#path} agree with the on-the-fly cascade
   * computed by {@link #referencePaths}.
   *
   * <p><b>Input cascade.</b> When {@link KnownAttribute#INPUT_PATH global inputPath} is set,
   * an unset {@code psiInputPath} inherits all its folders. When {@code inputPath} is unset, no
   * input default is applied.
   *
   * <p><b>Output cascade.</b> Two-level chain rooted at {@code parserOutputPath}:
   * {@code psiOutputDir} → {@code parserOutputPath}; {@code syntaxElementTypeHolderOutputPath}
   * → {@code parserOutputPath}, because the Kotlin syntax-api parser references the syntax
   * element types and must stay compilable on its own (e.g. a common parser module next to a
   * JVM-only PSI module); the {@code IElementType} artifacts ({@code elementTypeHolderOutputPath},
   * {@code elementTypeConverterFactoryOutputPath}) → effective {@code psiOutputDir} (which
   * itself may be the parser dir if PSI is unset), because they reference PSI classes. When
   * {@code parserOutputPath} is unset, no output default is applied.
   *
   * <p>Input and output cascades touch disjoint key sets, so their order does not matter.
   */
  private static @NotNull Map<KnownAttribute<?>, List<Path>> applyCascade(@NotNull Map<KnownAttribute<?>, List<Path>> explicit) {
    Map<KnownAttribute<?>, List<Path>> next = new HashMap<>(explicit);

    List<Path> inputGlobal = next.get(KnownAttribute.INPUT_PATH);
    if (inputGlobal != null && !inputGlobal.isEmpty()) {
      next.putIfAbsent(KnownAttribute.PSI_INPUT_PATH, inputGlobal);
    }

    List<Path> parser = next.get(KnownAttribute.PARSER_OUTPUT_PATH);
    if (parser != null && !parser.isEmpty()) {
      next.putIfAbsent(KnownAttribute.PSI_OUTPUT_DIR, parser);
      List<Path> psi = next.get(KnownAttribute.PSI_OUTPUT_DIR);
      next.putIfAbsent(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH, psi);
      next.putIfAbsent(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH, parser);
      next.putIfAbsent(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH, psi);
    }

    return Map.copyOf(next);
  }

  /**
   * Cascade lookup keyed on a class-reference FQN attribute (e.g. {@code mixin},
   * {@code parserClass}). Used by {@code PsiHelperFactory} to scope reference resolution for
   * each FQN attribute to the directory trees it points into. Returns every effective folder:
   * one or more for an input attribute, one for an output attribute.
   * <ol>
   *   <li>Specific {@code *InputPath} sibling per {@link #INPUT_FOR} — if non-empty,
   *       returned. Otherwise falls through to the global {@code inputPath}.</li>
   *   <li>Specific {@code *OutputPath} sibling per {@link #OUTPUT_FOR} — resolved via
   *       {@link BnfPathsResolution#paths}. Output attributes do <i>not</i> fall back to the
   *       global {@code inputPath}.</li>
   *   <li>Global {@link KnownAttribute#INPUT_PATH} — if non-empty, returned.</li>
   *   <li>Otherwise empty.</li>
   * </ol>
   */
  public static @NotNull List<Path> referencePaths(@NotNull BnfPathsResolution resolution,
                                                   @Nullable KnownAttribute<?> fqnAttribute) {
    if (fqnAttribute != null) {
      KnownAttribute<ListValue> input = INPUT_FOR.get(fqnAttribute);
      if (input != null) {
        List<Path> p = resolution.paths(input);
        if (!p.isEmpty()) return p;
        // fall through to global inputPath
      }
      else {
        KnownAttribute<String> output = OUTPUT_FOR.get(fqnAttribute);
        if (output != null) {
          // output attributes do not fall back to the global inputPath default
          return resolution.paths(output);
        }
      }
    }
    return resolution.paths(KnownAttribute.INPUT_PATH);
  }

  /**
   * Single-path variant of {@link #referencePaths}: the first effective folder, or {@code null}.
   * A multi-valued input attribute collapses to its first folder; use {@link #referencePaths}
   * when every folder matters.
   */
  public static @Nullable Path referencePath(@NotNull BnfPathsResolution resolution,
                                             @Nullable KnownAttribute<?> fqnAttribute) {
    List<Path> list = referencePaths(resolution, fqnAttribute);
    return list.isEmpty() ? null : list.get(0);
  }

  private static @Nullable Path findParserPathInProject(@NotNull BnfFile bnfFile, VirtualFile bnfVf) {
    String parserClass = getRootAttribute(bnfFile, KnownAttribute.PARSER_CLASS);
    if (!StringUtil.isNotEmpty(parserClass)) {
      return null;
    }

    return inferTargetDirectory(
      bnfFile.getProject(),
      bnfVf,
      StringUtil.getShortName(parserClass) + ".java",
      StringUtil.getPackageName(parserClass),
      true,
      true
    );
  }

  /**
   * Read-only sibling of {@link org.intellij.grammar.generator.batch.FileGeneratorUtil#getTargetDirectoryFor}: applies the same
   * root-selection and package-append logic but never invokes a write action and never creates
   * directories. Returns the would-be absolute {@link Path} as if generation had run, or
   * {@code null} when a root cannot be guessed.
   *
   * <p>This is the inference half shared between {@link #compute} (editor read context, no
   * creation) and {@code FileGeneratorUtil.getTargetDirectoryFor} (write context, layers a
   * {@code createDirectoryIfMissing} on top).
   */
  public static @Nullable Path inferTargetDirectory(@NotNull Project project,
                                                    @NotNull VirtualFile sourceFile,
                                                    @Nullable String targetFile,
                                                    @Nullable String targetPackage,
                                                    boolean returnRoot,
                                                    boolean preferGenRoot) {
    boolean hasPackage = StringUtil.isNotEmpty(targetPackage);
    ProjectRootManager rootManager = ProjectRootManager.getInstance(project);
    PackageIndex packageIndex = PackageIndex.getInstance(project);
    ProjectFileIndex fileIndex = ProjectFileIndex.getInstance(project);

    VirtualFile existingFile = findExistingFile(project, targetFile, targetPackage, fileIndex, packageIndex);
    VirtualFile existingFileRoot =
      existingFile == null ? null :
      fileIndex.isInSourceContent(existingFile) ? fileIndex.getSourceRootForFile(existingFile) :
      fileIndex.isInContent(existingFile) ? fileIndex.getContentRootForFile(existingFile) : null;

    boolean preferSourceRoot = hasPackage && !preferGenRoot;
    VirtualFile[] sourceRoots = rootManager.getContentSourceRoots();
    VirtualFile[] contentRoots = rootManager.getContentRoots();
    VirtualFile virtualRoot = existingFileRoot != null ? existingFileRoot :
                              preferSourceRoot && fileIndex.isInSource(sourceFile) ? fileIndex.getSourceRootForFile(sourceFile) :
                              fileIndex.isInContent(sourceFile) ? fileIndex.getContentRootForFile(sourceFile) :
                              ArrayUtil.getFirstElement(preferSourceRoot && sourceRoots.length > 0 ? sourceRoots : contentRoots);
    if (virtualRoot == null) return null;

    String packagePrefix = StringUtil.notNullize(packageIndex.getPackageNameByDirectory(virtualRoot));
    String genDirName = Options.GEN_DIR.get();
    boolean newGenRoot = !fileIndex.isInSourceContent(virtualRoot);
    String relativePath = (hasPackage && newGenRoot ? genDirName + "/" + targetPackage :
                           hasPackage ? StringUtil.trimStart(StringUtil.trimStart(targetPackage, packagePrefix), ".") :
                           newGenRoot ? genDirName : "").replace('.', '/');
    Path rootPath;
    try {
      rootPath = Paths.get(virtualRoot.getPath());
    }
    catch (InvalidPathException e) {
      return null;
    }
    if (returnRoot) {
      return newGenRoot ? rootPath.resolve(genDirName) : rootPath;
    }
    return relativePath.isEmpty() ? rootPath : rootPath.resolve(relativePath);
  }

  private static @Nullable VirtualFile findExistingFile(@NotNull Project project,
                                                        @Nullable String targetFile,
                                                        @Nullable String targetPackage,
                                                        @NotNull ProjectFileIndex fileIndex,
                                                        @NotNull PackageIndex packageIndex) {
    if (targetFile == null) return null;
    Collection<VirtualFile> fromIndex = FilenameIndex.getVirtualFilesByName(targetFile, ProjectScope.getProjectScope(project));
    List<VirtualFile> files = new ArrayList<>(fromIndex);
    files.sort((f1, f2) -> {
      boolean b1 = fileIndex.isInSource(f1);
      boolean b2 = fileIndex.isInSource(f2);
      if (b1 != b2) return b1 ? -1 : 1;
      return Integer.compare(f1.getPath().length(), f2.getPath().length());
    });
    for (VirtualFile file : files) {
      String existingFilePackage = packageIndex.getPackageNameByDirectory(file.getParent());
      if (StringUtil.isEmpty(targetPackage) || existingFilePackage == null || targetPackage.equals(existingFilePackage)) {
        return file;
      }
    }
    return null;
  }
}
