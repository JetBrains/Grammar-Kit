/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.java;

import com.intellij.util.SmartList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;

public class TypeParameterInfo {
  private final String name;
  final List<String> extendsList;
  private final List<String> annotations;

  public TypeParameterInfo(@Nullable String name,
                           @NotNull List<String> extendsList,
                           @NotNull List<String> annotations) {
    this.name = name;
    this.extendsList = extendsList;
    this.annotations = annotations;
  }

  public TypeParameterInfo(@NotNull String name) {
    this(name, new SmartList<>(), new SmartList<>());
  }

  private static final Pattern TYPE_ANNOTATION = Pattern.compile("@[\\w.$]+\\s+");
  private static final Pattern IDENTIFIER = Pattern.compile("[\\p{javaJavaIdentifierPart}]+");

  static String withoutTypeAnnotations(String type) {
    return type.indexOf('@') < 0 ? type : TYPE_ANNOTATION.matcher(type).replaceAll("");
  }

  /** The generated method supplies this as the receiver, so callers cannot choose T. */
  public static @Nullable String getReceiverBound(List<TypeParameterInfo> parameters, List<String> types) {
    if (parameters.size() != 1 || types.size() < 3) return null;
    TypeParameterInfo parameter = parameters.get(0);
    if (parameter.extendsList.size() != 1) return null;
    String bound = withoutTypeAnnotations(parameter.extendsList.get(0));
    if (bound.contains("<") || "java.lang.Object".equals(bound)) return null;

    // All helpers mark direct parameter variables as <T>. Only ASM marks the return type too.
    String marker = "<" + parameter.name + ">";
    if (!marker.equals(withoutTypeAnnotations(types.get(1)))) return null;
    String result = withoutTypeAnnotations(types.get(0));
    if (!marker.equals(result) && !result.equals(parameter.name)) return null;
    for (int i = 3; i < types.size(); i += 2) {
      var identifiers = IDENTIFIER.matcher(withoutTypeAnnotations(types.get(i)));
      while (identifiers.find()) {
        if (identifiers.group().equals(parameter.name)) return null;
      }
    }
    return bound;
  }

  public String getName() {
    return name;
  }

  public List<String> getExtendsList() {
    return extendsList;
  }

  public List<String> getAnnotations() {
    return annotations;
  }
}
