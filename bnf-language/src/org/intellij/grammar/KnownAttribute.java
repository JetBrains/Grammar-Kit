/*
 * Copyright 2011-2025 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar;

import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.io.FileUtil;
import org.intellij.grammar.generator.CommonBnfConstants;
import org.intellij.grammar.generator.java.JavaBnfConstants;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * A typed, named attribute recognized by the BNF grammar tooling.
 * <p>
 * Each instance represents one well-known attribute that can appear in a {@code .bnf} file
 * (e.g. {@code parserClass}, {@code extends}, {@code pin}, {@code tokens}). The attribute carries
 * its name, value type, default value, and a {@link #isGlobal() global} flag indicating whether
 * it applies to the entire grammar (global) or to individual rules (rule-level).
 * <p>
 * All instances are registered in a global registry at class-initialization time and are
 * accessible by name via {@link #getAttribute(String)} or in bulk via {@link #getAttributes()}.
 * Registration is enforced to be unique per name.
 * <p>
 * Use {@link #ensureValue(Object)} to coerce a raw attribute value (typically obtained from the
 * PSI) to the declared type, falling back to the default when the value is missing or of an
 * incompatible type. {@link ListValue} is the value type used for list-shaped attributes such as
 * {@code tokens}, {@code methods}, and {@code parserImports}.
 *
 * @author gregsh
 */
public class KnownAttribute<T> {
  private static final Map<String, KnownAttribute<?>> ourAttributes = new TreeMap<>();

  public static @NotNull Collection<KnownAttribute<?>> getAttributes() { return Collections.unmodifiableCollection(ourAttributes.values()); }
  public static @Nullable KnownAttribute<?> getAttribute(@Nullable String name) { return name == null ? null : ourAttributes.get(name); }

  private static final ListValue EMPTY_LIST = new ListValue();

  public static final KnownAttribute<String>       CLASS_HEADER              = create(true, String.class, "classHeader", CommonBnfConstants.CLASS_HEADER_DEF);
  public static final KnownAttribute<ListValue>    GENERATE                  = create(true, ListValue.class, "generate", EMPTY_LIST);
  public static final KnownAttribute<Boolean>      GENERATE_PSI              = create(true, Boolean.class, "generatePsi", true);
  public static final KnownAttribute<Boolean>      GENERATE_TOKENS           = create(true, Boolean.class, "generateTokens", true);
  public static final KnownAttribute<Boolean>      GENERATE_TOKEN_ACCESSORS  = create(true, Boolean.class, "generateTokenAccessors", false);
  public static final KnownAttribute<Integer>      GENERATE_FIRST_CHECK      = create(true, Integer.class, "generateFirstCheck", 2);
  public static final KnownAttribute<Boolean>      EXTENDED_PIN              = create(true, Boolean.class, "extendedPin", true);

  public static final KnownAttribute<ListValue>    PARSER_IMPORTS            = create(true, ListValue.class, "parserImports", EMPTY_LIST);
  public static final KnownAttribute<String>       PSI_CLASS_PREFIX          = create(true, String.class, "psiClassPrefix", "");
  public static final KnownAttribute<String>       PSI_IMPL_CLASS_SUFFIX     = create(true, String.class, "psiImplClassSuffix", "Impl");
  public static final KnownAttribute<String>       PSI_TREE_UTIL_CLASS       = create(true, String.class, "psiTreeUtilClass", JavaBnfConstants.PSI_TREE_UTIL_CLASS);
  public static final KnownAttribute<String>       PSI_PACKAGE               = create(true, String.class, "psiPackage", "generated.psi");
  public static final KnownAttribute<String>       PSI_IMPL_PACKAGE          = create(true, String.class, "psiImplPackage", "generated.psi.impl");
  public static final KnownAttribute<String>       PSI_VISITOR_NAME          = create(true, String.class, "psiVisitorName", "Visitor");
  public static final KnownAttribute<String>       PSI_IMPL_UTIL_CLASS       = create(true, String.class, "psiImplUtilClass", null);
  public static final KnownAttribute<String>       TOKEN_TYPE_CLASS          = create(true, String.class, "tokenTypeClass", JavaBnfConstants.IELEMENTTYPE_CLASS);
  public static final KnownAttribute<String>       PARSER_CLASS              = create(true, String.class, "parserClass", "generated.GeneratedParser");
  public static final KnownAttribute<String>       PARSER_UTIL_CLASS         = create(true, String.class, "parserUtilClass", JavaBnfConstants.GPUB_CLASS);
  public static final KnownAttribute<String>       ELEMENT_TYPE_HOLDER_CLASS = create(true, String.class, "elementTypeHolderClass", "generated.GeneratedTypes");
  public static final KnownAttribute<String>       ELEMENT_TYPE_PREFIX       = create(true, String.class, "elementTypePrefix", "");
  public static final KnownAttribute<String>       TOKEN_TYPE_FACTORY        = create(true, String.class, "tokenTypeFactory", null);

  public static final KnownAttribute<String>       EXTENDS                    = create(false, String.class, "extends", JavaBnfConstants.AST_WRAPPER_PSI_ELEMENT_CLASS);
  public static final KnownAttribute<ListValue>    IMPLEMENTS                 = create(false, ListValue.class, "implements", ListValue.singleValue( null, JavaBnfConstants.PSI_ELEMENT_CLASS));
  public static final KnownAttribute<String>       ELEMENT_TYPE               = create(false, String.class, "elementType", null);
  public static final KnownAttribute<String>       FALLBACK_STUB_ELEMENT_TYPE = create(false, String.class, "fallbackStubElementType", JavaBnfConstants.ISTUBELEMENTTYPE_CLASS);
  public static final KnownAttribute<String>       ELEMENT_TYPE_CLASS         = create(false, String.class, "elementTypeClass", JavaBnfConstants.IELEMENTTYPE_CLASS);
  public static final KnownAttribute<String>       ELEMENT_TYPE_FACTORY       = create(false, String.class, "elementTypeFactory", null);
  public static final KnownAttribute<Object>       PIN                        = create(false, Object.class, "pin", -1);
  public static final KnownAttribute<String>       MIXIN                      = create(false, String.class, "mixin", null);
  public static final KnownAttribute<String>       RECOVER_WHILE              = create(false, String.class, "recoverWhile", null);
  public static final KnownAttribute<String>       NAME                       = create(false, String.class, "name", null);

  public static final KnownAttribute<Boolean>      EXTRA_ROOT                = create(false, Boolean.class, "extraRoot", false);
  public static final KnownAttribute<Boolean>      RIGHT_ASSOCIATIVE         = create(false, Boolean.class, "rightAssociative", false);
  public static final KnownAttribute<String>       CONSUME_TOKEN_METHOD      = create(false, String.class,  "consumeTokenMethod", "consumeToken");

  public static final KnownAttribute<String>       STUB_CLASS                = create(false, String.class,  "stubClass", null);

  public static final KnownAttribute<ListValue>    METHODS                   = create(false, ListValue.class, "methods", EMPTY_LIST);
  public static final KnownAttribute<ListValue>    HOOKS                     = create(false, ListValue.class, "hooks", EMPTY_LIST);
  public static final KnownAttribute<ListValue>    TOKENS                    = create(true, ListValue.class, "tokens", EMPTY_LIST);

  //Syntax api
  // Deprecated: relative to the BNF file's content root and honored only in Kotlin (syntax-api) mode; use PSI_OUTPUT_DIR.
  public static final KnownAttribute<String> PSI_OUTPUT_PATH                      = create(true, String.class, "psiOutputPath", "");
  public static final KnownAttribute<String> SYNTAX_ELEMENT_TYPE_HOLDER_CLASS     = create(true, String.class, "syntaxElementTypeHolderClass", "generated.GeneratedSyntaxElementTypes");
  public static final KnownAttribute<String> SYNTAX_ELEMENT_TYPE_FACTORY          = create(false, String.class, "syntaxElementTypeFactory", null);
  public static final KnownAttribute<String> ELEMENT_TYPE_CONVERTER_FACTORY_CLASS = create(true, String.class, "elementTypeConverterFactoryClass", "generated.GeneratedSyntaxElementTypeConverterFactory");
  public static final KnownAttribute<String> SYNTAX_PARSER_UTIL_OBJECT            = create(true, String.class, "syntaxParserUtilObject", "");

  // Explicit output directory overrides; resolved relative to the BNF file's parent. null = derive default location.
  public static final KnownAttribute<String> PARSER_OUTPUT_PATH                         = create(true, String.class, "parserOutputPath", null);
  public static final KnownAttribute<String> PSI_OUTPUT_DIR                             = create(true, String.class, "psiOutputDir", null);
  public static final KnownAttribute<String> ELEMENT_TYPE_HOLDER_OUTPUT_PATH            = create(true, String.class, "elementTypeHolderOutputPath", null);
  public static final KnownAttribute<String> SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH     = create(true, String.class, "syntaxElementTypeHolderOutputPath", null);
  public static final KnownAttribute<String> ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH = create(true, String.class, "elementTypeConverterFactoryOutputPath", null);

  // Input folders; resolved relative to the BNF file's parent. They bound where PsiHelper looks up
  // project classes named by the grammar (psiInputPath: mixin, extends, stubClass, implements,
  // psiImplUtilClass; inputPath: the rest, and the fallback of psiInputPath). Unset inputPath = the
  // BNF file's parent folder, never the whole project. No effect on AsmHelper / ReflectionHelper
  // (headless, class-loader based). Each takes one folder or a list of folders; the scope is their union.
  public static final KnownAttribute<ListValue> INPUT_PATH      = create(true, ListValue.class, "inputPath",     EMPTY_LIST);
  public static final KnownAttribute<ListValue> PSI_INPUT_PATH  = create(true, ListValue.class, "psiInputPath",  EMPTY_LIST);

  private final boolean myGlobal;
  private final String myName;
  private final Class<T> myClazz;
  private final T myDefaultValue;

  private static <T> KnownAttribute<T> create(boolean global, @NotNull Class<T> clazz, @NotNull String name, @Nullable T defaultValue) {
    return new KnownAttribute<>(global, name, clazz, defaultValue);
  }

  private KnownAttribute(boolean global, @NotNull String name, @NotNull Class<T> clazz, @Nullable T defaultValue) {
    myName = name;
    myClazz = clazz;
    myDefaultValue = defaultValue;
    myGlobal = global;
    KnownAttribute<?> prev = ourAttributes.put(name, this);
    assert prev == null : name + " attribute already defined";
  }

  public @NotNull String getName() {
    return myName;
  }

  public boolean isGlobal() {
    return myGlobal;
  }

  public @Nullable T getDefaultValue() {
    return myDefaultValue;
  }

  public @Nullable T ensureValue(@Nullable Object o) {
    if (o == null) return getDefaultValue();
    if (myClazz == ListValue.class && o instanceof String) {
      return (T)ListValue.singleValue(null, (String)o);
    }
    if (myClazz.isInstance(o)) return (T)o;
    return getDefaultValue();
  }

  @Override
  public String toString() {
    return myName;
  }

  public @Nullable String getDescription() {
    try {
      InputStream resourceAsStream = getClass().getResourceAsStream("/messages/attributeDescriptions/" + getName() + ".html");
      return resourceAsStream == null ? null : FileUtil.loadTextAndClose(resourceAsStream);
    }
    catch (IOException e) {
      return null;
    }
  }

  public static @Nullable KnownAttribute<?> getCompatibleAttribute(String name) {
    return getAttribute(name);
  }

  public static final class ListValue extends LinkedList<Pair<String, String>> {
    public static @NotNull ListValue singleValue(String s1, String s2) {
      ListValue t = new ListValue();
      t.add(Pair.create(s1, s2));
      return t;
    }

    public @NotNull List<String> asStrings() {
      List<String> t = new ArrayList<>();
      for (Pair<String, String> pair : this) {
        if (pair.first != null) t.add(pair.first);
        else if (pair.second != null) t.add(pair.second);
      }
      return t;
    }

    public @NotNull Map<String, String> asMap() {
      return asMap(false);
    }

    public @NotNull Map<String, String> asInverseMap() {
      return asMap(true);
    }

    private @NotNull Map<String, String> asMap(boolean inverse) {
      Map<String, String> t = new LinkedHashMap<>();
      for (Pair<String, String> pair : this) {
        String key = inverse ? pair.second : pair.first;
        String value = inverse ? pair.first : pair.second;
        if (key != null) t.put(key, value);
      }
      return Collections.unmodifiableMap(t);
    }
  }
}
