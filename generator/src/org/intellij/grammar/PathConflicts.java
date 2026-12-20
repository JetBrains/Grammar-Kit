/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar;

import org.jetbrains.annotations.NotNull;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Merges CLI-supplied path overrides with paths declared in the grammar file.
 * Per-attribute semantics: CLI wins on collision; for a multi-valued input attribute the CLI
 * folders replace the grammar ones as a whole. When both sides set the same attribute to
 * different absolute paths, a conflict is reported. In strict mode, conflicts abort
 * generation; otherwise they are printed as warnings and the CLI value takes effect.
 */
final class PathConflicts {
  private PathConflicts() {
  }

  /**
   * Merge {@code cli} into {@code grammar}. Attributes only on one side pass through
   * unchanged. Attributes on both sides with equal {@link Path}s pass through silently.
   * Attributes on both sides with different paths produce a warning (strict=false) or a
   * thrown {@link ConflictException} after all conflicts have been printed (strict=true).
   */
  public static @NotNull Map<KnownAttribute<?>, List<Path>> merge(@NotNull Map<KnownAttribute<?>, List<Path>> cli,
                                                                  @NotNull Map<KnownAttribute<?>, List<Path>> grammar,
                                                                  boolean strict,
                                                                  @NotNull PrintStream warnSink) {
    List<String> conflicts = new ArrayList<>();
    Map<KnownAttribute<?>, List<Path>> merged = new HashMap<>(grammar);
    for (Map.Entry<KnownAttribute<?>, List<Path>> e : cli.entrySet()) {
      KnownAttribute<?> attr = e.getKey();
      List<Path> cliPath = e.getValue();
      List<Path> grammarPath = grammar.get(attr);
      if (grammarPath != null && !grammarPath.equals(cliPath)) {
        String msg = attr.getName() + ": CLI value '" + text(cliPath) + "' overrides grammar value '" + text(grammarPath) + "'";
        conflicts.add(msg);
        if (!strict) warnSink.println("warning: " + msg);
      }
      merged.put(attr, cliPath);
    }
    if (strict && !conflicts.isEmpty()) {
      for (String c : conflicts) warnSink.println("error: " + c);
      throw new ConflictException(conflicts);
    }
    return merged;
  }

  /** One folder as itself, several as a list, so that the warning of a single-valued attribute reads as before. */
  private static @NotNull String text(@NotNull List<Path> paths) {
    return paths.size() == 1 ? paths.get(0).toString() : paths.toString();
  }

  public static final class ConflictException extends RuntimeException {
    private final List<String> conflicts;

    ConflictException(@NotNull List<String> conflicts) {
      super("path conflicts in --strict-paths mode: " + conflicts.size());
      this.conflicts = List.copyOf(conflicts);
    }

    public @NotNull List<String> conflicts() {
      return conflicts;
    }
  }
}
