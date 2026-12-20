/*
 * Copyright 2011-2025 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.generator;

import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.intellij.grammar.psi.BnfAttributes.getRootAttribute;

public class JavaBnfGeneratorTest extends AbstractBnfGeneratorTest {
  public JavaBnfGeneratorTest() {
    super("java", ".java");
  }

  @Override
  protected @NotNull String loadFile(@NotNull String path) throws IOException {
    return super.loadFile(path).replaceAll("parser-api=\"syntax\"", "");
  }

  public void testSmall() throws Exception {
    doParserTest();
  }

  public void testAutopin() throws Exception {
    doParserTest();
  }

  public void testExternalRules() throws Exception {
    doParserTest();
  }

  public void testExternalRulesLambdas() throws Exception {
    doParserTest();
  }

  public void testLeftAssociative() throws Exception {
    doParserTest();
  }

  public void testPsiGen() throws Exception {
    doPsiTest();
  }

  public void testPsiAccessors() throws Exception {
    doPsiTest();
  }

  public void testPsiStart() throws Exception {
    doPsiTest();
  }

  public void testExprParser() throws Exception {
    doPsiTest();
  }

  public void testTokenSequence() throws Exception {
    doParserTest();
  }

  public void testTo() throws Exception {
    doParserTest();
  }

  public void testTokenChoice() throws Exception {
    doPsiTest();
  }

  public void testTokenChoiceNoSets() throws Exception {
    doPsiTest();
  }

  public void testStub() throws Exception {
    doPsiTest();
  }

  public void testStubFallback() throws Exception {
    doGenTest(true);
  }

  public void testUtilMethods() throws Exception {
    doPsiTest();
  }

  public void testBindersAndHooks() throws Exception {
    doParserTest();
  }

  public void testAutoRecovery() throws Exception {
    doPsiTest();
  }

  public void testConsumeMethods() throws Exception {
    doParserTest();
  }

  public void testGenOptions() throws Exception {
    doPsiTest();
  }

  public void testDollar() throws Exception {
    doParserTest();
  }

  public void testUpperRules() throws Exception {
    doPsiTest();
  }

  public void testFixes() throws Exception {
    doPsiTest();
  }

  public void testEmpty() throws IOException {
    doTestEmpty();
  }

  @Override
  protected @NotNull List<@NotNull Generator> createGenerators(@NotNull BnfFile psiFile,
                                                               @NotNull String outputPath,
                                                               @NotNull OutputOpener outputOpener) {
    java.nio.file.Path parserPath    = resolveTestPath(psiFile, KnownAttribute.PARSER_OUTPUT_PATH);
    java.nio.file.Path etHolderPath  = resolveTestPath(psiFile, KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH);
    java.nio.file.Path converterPath = resolveTestPath(psiFile, KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH);
    // The deprecated psiOutputPath is ignored in Java mode, and no Java test grammar sets psiOutputDir.
    java.util.Map<KnownAttribute<?>, List<java.nio.file.Path>> map = new java.util.HashMap<>();
    map.put(KnownAttribute.PARSER_OUTPUT_PATH, List.of(parserPath != null ? parserPath : java.nio.file.Path.of(outputPath)));
    if (etHolderPath != null) map.put(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH, List.of(etHolderPath));
    if (converterPath != null) map.put(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH, List.of(converterPath));
    org.intellij.grammar.BnfPathsResolution paths = org.intellij.grammar.BnfPaths.resolveExplicit(map);
    return List.of(new JavaParserGenerator(psiFile, "", "", outputOpener, paths));
  }

  private @Nullable java.nio.file.Path resolveTestPath(@NotNull BnfFile psiFile, @NotNull KnownAttribute<String> attr) {
    String relative = getRootAttribute(psiFile, attr);
    if (relative == null) return null;
    String projectPath = myFullDataPath.substring(0, myFullDataPath.lastIndexOf(File.separatorChar) + 1);
    return java.nio.file.Path.of(projectPath + relative);
  }
}
