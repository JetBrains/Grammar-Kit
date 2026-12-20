/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */
package org.intellij.grammar;

import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exhaustive coverage of {@link BnfPaths#resolve} and {@link BnfPathsResolution} — the cached
 * single source of truth for {@code *OutputPath} resolution.
 */
public class BnfPathsResolutionTest extends JavaCodeInsightFixtureTestCase {

  /** Build a BNF file in the test fixture and return its parsed BnfFile. */
  private @NotNull BnfFile bnfWith(@NotNull String name, @NotNull String content) {
    return (BnfFile)myFixture.configureByText(name, content);
  }

  private @NotNull Path bnfParent(@NotNull BnfFile bnfFile) {
    VirtualFile vf = bnfFile.getOriginalFile().getVirtualFile();
    assertNotNull("BnfFile has no VFS file", vf);
    return Path.of(vf.getParent().getPath());
  }

  // ---- Direct path lookup ---------------------------------------------------

  public void testEachOutputPathReturnsAbsoluteResolved() {
    BnfFile bnf = bnfWith("g.bnf", """
      {
        parserClass="com.example.MyParser"
        parserOutputPath="../parser"
        psiOutputDir="../psi"
        elementTypeHolderOutputPath="../et"
        syntaxElementTypeHolderOutputPath="../syntax"
        elementTypeConverterFactoryOutputPath="../conv"
      }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    Path parent = bnfParent(bnf);
    assertEquals(parent.resolve("../parser").normalize(),  paths.path(KnownAttribute.PARSER_OUTPUT_PATH));
    assertEquals(parent.resolve("../psi").normalize(),     paths.path(KnownAttribute.PSI_OUTPUT_DIR));
    assertEquals(parent.resolve("../et").normalize(),      paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(parent.resolve("../syntax").normalize(),  paths.path(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(parent.resolve("../conv").normalize(),    paths.path(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH));
  }

  // ---- psiOutputDir and the deprecated psiOutputPath ------------------------

  public void testPsiOutputDirIsRelativeToBnfParentInJavaMode() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" psiOutputDir="../psi" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    // Checked through the IElementType holder, which follows the effective PSI dir.
    assertEquals(bnfParent(bnf).resolve("../psi").normalize(),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testPsiOutputPathIsIgnoredInJavaMode() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" psiOutputPath="../psi" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(bnfParent(bnf).resolve("../parser").normalize(),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testPsiOutputPathInKotlinModeIsRelativeToContentRoot() {
    BnfFile bnf = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      { generate=[parser-api="syntax"] parserOutputPath="../parser" psiOutputPath="psi-out" }
      root ::= 'a'
      """);
    VirtualFile contentRoot = ProjectFileIndex.getInstance(getProject()).getContentRootForFile(bnf.getVirtualFile());
    assertNotNull(contentRoot);
    assertFalse("The grammar must not sit in its content root", contentRoot.equals(bnf.getVirtualFile().getParent()));
    assertTrue("The fixture content root is a source root", ProjectFileIndex.getInstance(getProject()).isInSourceContent(contentRoot));

    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(Path.of(contentRoot.getPath()).resolve("psi-out"),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testPsiOutputDirWinsOverPsiOutputPathInKotlinMode() {
    BnfFile bnf = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      { generate=[parser-api="syntax"] parserOutputPath="../parser" psiOutputPath="psi-out" psiOutputDir="../psi-dir" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(bnfParent(bnf).resolve("../psi-dir").normalize(),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  // ---- Output-path fallback chain ------------------------------------------

  public void testPsiOutputFallsBackToParserOutput() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(paths.path(KnownAttribute.PARSER_OUTPUT_PATH),
                 paths.path(KnownAttribute.PSI_OUTPUT_DIR));
  }

  public void testEtHolderFallsBackToParserOutputWhenPsiUnset() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(paths.path(KnownAttribute.PARSER_OUTPUT_PATH),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testEtHolderFallsBackToPsiOutputWhenPsiSet() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" psiOutputDir="../psi" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    // Element-type artifacts travel with PSI rather than the parser.
    assertEquals(paths.path(KnownAttribute.PSI_OUTPUT_DIR),
                 paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testSyntaxHolderFallsBackToParserOutputWhenPsiSet() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" psiOutputDir="../psi" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    // The syntax-api parser references the syntax element types, so they stay with the parser.
    assertEquals(paths.path(KnownAttribute.PARSER_OUTPUT_PATH),
                 paths.path(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  public void testConverterFallsBackToPsiOutput() {
    BnfFile bnf = bnfWith("g.bnf", """
      { parserOutputPath="../parser" psiOutputDir="../psi" }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    assertEquals(paths.path(KnownAttribute.PSI_OUTPUT_DIR),
                 paths.path(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH));
  }

  public void testExplicitOverridesShadowFallbacks() {
    BnfFile bnf = bnfWith("g.bnf", """
      {
        parserOutputPath="../parser"
        psiOutputDir="../psi"
        elementTypeHolderOutputPath="../et"
      }
      root ::= 'a'
      """);
    BnfPathsResolution paths = BnfPaths.resolve(bnf);
    Path parent = bnfParent(bnf);
    assertEquals(parent.resolve("../et").normalize(), paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertNotSame(paths.path(KnownAttribute.PARSER_OUTPUT_PATH),
                  paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
  }

  // ---- Construction from explicit map (test fixtures + Main.java path) ----

  public void testEveryOutputAttributeCascadesToParserWhenPsiUnset() {
    BnfPathsResolution paths = BnfPaths.resolveExplicit(
      Map.of(KnownAttribute.PARSER_OUTPUT_PATH, List.of(Path.of("/tmp/parser"))));
    // No PSI override: the cascade collapses to parser for every dependent attribute.
    assertEquals(Path.of("/tmp/parser"), paths.path(KnownAttribute.PSI_OUTPUT_DIR));
    assertEquals(Path.of("/tmp/parser"), paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(Path.of("/tmp/parser"), paths.path(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(Path.of("/tmp/parser"), paths.path(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH));
  }

  public void testEtAttributesCascadeToPsiWhenPsiSet() {
    Map<KnownAttribute<?>, List<Path>> map = new HashMap<>();
    map.put(KnownAttribute.PARSER_OUTPUT_PATH, List.of(Path.of("/tmp/parser")));
    map.put(KnownAttribute.PSI_OUTPUT_DIR, List.of(Path.of("/tmp/psi")));
    BnfPathsResolution paths = BnfPaths.resolveExplicit(map);
    // IElementType artifacts travel with PSI, not the parser, when PSI has its own root;
    // the syntax element types stay with the parser that references them.
    assertEquals(Path.of("/tmp/psi"), paths.path(KnownAttribute.ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(Path.of("/tmp/parser"), paths.path(KnownAttribute.SYNTAX_ELEMENT_TYPE_HOLDER_OUTPUT_PATH));
    assertEquals(Path.of("/tmp/psi"), paths.path(KnownAttribute.ELEMENT_TYPE_CONVERTER_FACTORY_OUTPUT_PATH));
  }

  public void testPathStringReturnsExplicitValue() {
    Map<KnownAttribute<?>, List<Path>> map = new HashMap<>();
    map.put(KnownAttribute.PARSER_OUTPUT_PATH, List.of(Path.of("/tmp/parser")));
    map.put(KnownAttribute.PSI_OUTPUT_DIR, List.of(Path.of("/tmp/psi")));
    BnfPathsResolution paths = BnfPaths.resolveExplicit(map);
    assertEquals("/tmp/psi", paths.pathString(KnownAttribute.PSI_OUTPUT_DIR));
    assertEquals("/tmp/parser", paths.pathString(KnownAttribute.PARSER_OUTPUT_PATH));
  }

  public void testPathStringThrowsWhenOutputCascadeHasNoParserPath() {
    try {
      BnfPathsResolution.EMPTY.pathString(KnownAttribute.PARSER_OUTPUT_PATH);
      fail("expected IllegalStateException for empty resolution");
    }
    catch (IllegalStateException expected) {
      // PARSER_OUTPUT_PATH unset means the whole output cascade has nothing to fall back to.
    }
  }
}
