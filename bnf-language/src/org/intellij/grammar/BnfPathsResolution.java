/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable snapshot of every {@code *InputPath} / {@code *OutputPath} resolution for a single
 * BNF file. Pure data holder — no inference, no cascade. The map passed in is treated as the
 * fully resolved view: {@link #path} and {@link #pathString} are direct map lookups.
 *
 * <p>Each attribute resolves to a {@link List} of paths: a single-valued attribute carries a
 * one-element list, a multi-valued input attribute ({@code inputPath}, {@code psiInputPath}) one
 * entry per declared folder. {@link #path} returns the first element for callers that need one
 * directory; {@link #paths} returns the whole list.
 *
 * <p>Build via {@link BnfPaths#resolve(org.intellij.grammar.psi.BnfFile)} for a real file
 * (cached) or {@link BnfPaths#resolveExplicit(Map)} for a partial map (applies the
 * output-path cascade). Construct directly only when the map is already fully resolved.
 */
public final class BnfPathsResolution {
  public static final BnfPathsResolution EMPTY = new BnfPathsResolution(Map.of());

  private final Map<KnownAttribute<?>, List<Path>> myPaths;

  public BnfPathsResolution(@NotNull Map<KnownAttribute<?>, List<Path>> resolvedPaths) {
    Map<KnownAttribute<?>, List<Path>> copy = new HashMap<>();
    for (Map.Entry<KnownAttribute<?>, List<Path>> e : resolvedPaths.entrySet()) {
      List<Path> v = e.getValue();
      if (v != null && !v.isEmpty()) copy.put(e.getKey(), List.copyOf(v));
    }
    myPaths = Map.copyOf(copy);
  }

  /**
   * Effective absolute on-disk path for {@code attribute}, or {@code null} when the resolution
   * has no value for it (typically an input attribute the user didn't set, or an output
   * attribute on a resolution that has no {@code parserOutputPath} root). For a multi-valued
   * attribute this is the first folder of {@link #paths}.
   */
  public @Nullable Path path(@NotNull KnownAttribute<?> attribute) {
    List<Path> list = myPaths.get(attribute);
    return list == null ? null : list.get(0);
  }

  /**
   * Every effective absolute on-disk path for {@code attribute}, in declaration order; empty when
   * the resolution has no value for it. A single-valued attribute gives a one-element list.
   */
  public @NotNull List<Path> paths(@NotNull KnownAttribute<?> attribute) {
    return myPaths.getOrDefault(attribute, List.of());
  }

  /**
   * Same as {@link #path} but as a string and never null — throws {@link IllegalStateException}
   * when {@code attribute} has no resolved value. Use this when the caller requires a directory
   * and a missing one is a programming error (e.g. emitting an output artifact whose owning
   * attribute must resolve to a directory).
   */
  public @NotNull String pathString(@NotNull KnownAttribute<?> attribute) {
    Path p = path(attribute);
    if (p == null) {
      throw new IllegalStateException(
        "No path resolved for attribute '" + attribute.getName() + "'. " +
        "For output attributes, ensure parserOutputPath is set on the resolution (it acts as the " +
        "fallback for psi/etHolder/syntax/converter cascades).");
    }
    return p.toString();
  }
}
