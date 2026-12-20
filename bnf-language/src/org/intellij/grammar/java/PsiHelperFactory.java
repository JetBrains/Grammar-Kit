/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.java;

import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.GlobalSearchScopesCore;
import com.intellij.psi.search.ProjectScope;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtilCore;
import com.intellij.util.containers.ContainerUtil;
import org.intellij.grammar.BnfPaths;
import org.intellij.grammar.BnfPathsResolution;
import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.psi.BnfAttr;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Project-level service that builds {@link PsiHelper} instances tailored to a given context.
 * <p>
 * The helper's class-lookup scope is decided once at construction time by walking the context
 * to find an enclosing {@link BnfAttr} and consulting the cached {@link BnfPathsResolution} for
 * the file. The resolution applies the full {@code *InputPath} / {@code *OutputPath} cascade
 * (see {@link BnfPaths#referencePath}), including the global {@code inputPath} fallback for
 * input attributes.
 * <p>
 * Registered in {@code plugin-java.xml} only, never as a light service: without the Java plugin
 * {@code getService} must return {@code null}, so that callers fall back to {@link AsmHelper}
 * instead of building a {@link PsiHelper}, which needs {@code JavaPsiFacade}.
 */
public final class PsiHelperFactory {
  private final Project myProject;

  public PsiHelperFactory(@NotNull Project project) {
    myProject = project;
  }

  public static @NotNull PsiHelperFactory getInstance(@NotNull Project project) {
    return project.getService(PsiHelperFactory.class);
  }

  public @NotNull PsiHelper getInstance(@NotNull PsiElement context) {
    return new PsiHelper(myProject, computeReferenceScope(context));
  }

  /**
   * Returns a {@link PsiHelper} whose class-lookup scope is decided by
   * {@link BnfPaths#referencePaths}{@code (paths, fqnAttribute)}. Use this from contexts that
   * already hold a fully-resolved {@link BnfPathsResolution} (e.g. the build-time
   * {@code Generator}) to avoid re-resolving via the PSI cache, which may not reflect CLI
   * overrides or in-flight test fixtures.
   */
  public @NotNull PsiHelper getInstance(@NotNull BnfPathsResolution paths,
                                        @Nullable KnownAttribute<?> fqnAttribute) {
    return new PsiHelper(myProject, scopeFor(BnfPaths.referencePaths(paths, fqnAttribute)));
  }

  /**
   * Finds a project class that the bounded lookup of {@code fqnAttribute} misses; library classes
   * are always in scope. Returns the source root (or, outside source roots, the folder) that holds
   * {@code className} when the class is in the project sources but outside the {@code *InputPath}
   * scope of the attribute.
   * Returns {@code null} when the class is in scope, is not a project source class, or when the
   * attribute has no bounded scope.
   */
  public @Nullable VirtualFile findClassRootOutsideScope(@NotNull BnfPathsResolution paths,
                                                         @NotNull KnownAttribute<?> fqnAttribute,
                                                         @NotNull String className) {
    GlobalSearchScope scope = scopeFor(BnfPaths.referencePaths(paths, fqnAttribute));
    if (scope == null) return null;
    try {
      JavaPsiFacade facade = JavaPsiFacade.getInstance(myProject);
      if (facade.findClass(className, scope) != null) return null;
      PsiClass aClass = facade.findClass(className, GlobalSearchScope.projectScope(myProject));
      VirtualFile file = aClass == null ? null : PsiUtilCore.getVirtualFile(aClass);
      if (file == null) return null;
      VirtualFile root = ProjectFileIndex.getInstance(myProject).getSourceRootForFile(file);
      return root != null ? root : file.getParent();
    }
    catch (IndexNotReadyException e) {
      return null;
    }
  }

  private @Nullable GlobalSearchScope computeReferenceScope(@NotNull PsiElement context) {
    BnfFile bnfFile = context.getContainingFile() instanceof BnfFile f ? f : null;
    if (bnfFile == null) return null;

    BnfAttr enclosingAttr = PsiTreeUtil.getParentOfType(context, BnfAttr.class, false);
    KnownAttribute<?> fqnAttribute = enclosingAttr == null ? null : KnownAttribute.getAttribute(enclosingAttr.getName());
    BnfPathsResolution paths = BnfPaths.resolve(bnfFile);
    return scopeFor(BnfPaths.referencePaths(paths, fqnAttribute));
  }

  /**
   * The union of the input folders {@code dirs}. The input path bounds the project sources only.
   * Libraries (the IntelliJ SDK, jars) are binary, cheap to read and not reachable through any
   * input path, so they stay in scope.
   */
  private @Nullable GlobalSearchScope scopeFor(@NotNull List<Path> dirs) {
    List<VirtualFile> roots = new ArrayList<>();
    for (Path dir : dirs) {
      ContainerUtil.addIfNotNull(roots, VirtualFileManager.getInstance().findFileByNioPath(dir));
    }
    if (roots.isEmpty()) return null;
    return GlobalSearchScopesCore.directoriesScope(myProject, true, roots.toArray(VirtualFile.EMPTY_ARRAY))
      .uniteWith(ProjectScope.getLibrariesScope(myProject));
  }
}
