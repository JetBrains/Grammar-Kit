/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.inspection;

import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerImpl;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.navigation.GotoRelatedItem;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.impl.source.tree.CompositePsiElement;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;
import org.intellij.grammar.BnfPaths;
import org.intellij.grammar.BnfPathsResolution;
import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.generator.JavaParserGenerator;
import org.intellij.grammar.generator.OutputOpener;
import org.intellij.grammar.java.JavaHelper;
import org.intellij.grammar.java.PsiHelperFactory;
import org.intellij.grammar.psi.BnfFile;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * The input path bounds where the IDE looks up {@code mixin}, {@code implements} and
 * {@code psiImplUtilClass} classes. A project class outside it must be reported, not silently
 * dropped from generation.
 */
public class BnfInputPathInspectionTest extends JavaCodeInsightFixtureTestCase {

  private static final List<String> SELF_GRAMMARS = List.of("bnf-language/grammars/Grammar.bnf", "jflex-language/grammars/JFlex.bnf");

  private static final String UTIL = """
    package com.example;
    public class MyUtil {
      public static String getName(com.intellij.psi.PsiElement o) { return null; }
    }
    """;

  private static final String GRAMMAR = """
    {
      psiImplUtilClass="com.example.MyUtil"
      psiPackage="com.example.psi"
      psiImplPackage="com.example.psi.impl"
    }
    root ::= item
    item ::= 'a' {methods=[getName]}
    """;

  private static final String MIXIN = """
    package com.example;
    public class MyMixin extends com.intellij.extapi.psi.ASTWrapperPsiElement {
      public MyMixin(com.intellij.lang.ASTNode node) { super(node); }
    }
    """;

  /** {@link #GRAMMAR} with a mixin class besides the util class. */
  private static final String GRAMMAR_WITH_MIXIN = GRAMMAR.replace("{methods=[getName]}", "{methods=[getName] mixin=\"com.example.MyMixin\"}");

  /**
   * The fix adds the folder of the class to the unset inputPath and keeps the grammar's folder,
   * the default, in the list: the mixin there must not drop out of scope.
   */
  public void testClassOutsideInputPathIsReportedAndFixed() throws IOException {
    addSourceRoots("util-src", "grammars");
    myFixture.addFileToProject("util-src/com/example/MyUtil.java", UTIL);
    myFixture.addFileToProject("grammars/com/example/MyMixin.java", MIXIN);
    VirtualFile grammar = myFixture.addFileToProject("grammars/g.bnf", GRAMMAR_WITH_MIXIN).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    myFixture.enableInspections(BnfInputPathInspection.class);

    List<HighlightInfo> reported = inputPathWarnings();
    assertEquals(String.valueOf(reported), 1, reported.size());
    assertEquals("\"com.example.MyUtil\"", reported.get(0).getText());

    applyInputPathFix(reported.get(0), "inputPath", "../util-src");
    assertTrue(myFixture.getFile().getText(), myFixture.getFile().getText().contains("inputPath=[\".\" \"../util-src\"]"));
    assertEmpty(inputPathWarnings());
  }

  /** An explicit psiInputPath gets the folder of the class added; the folders it holds stay. */
  public void testExplicitPsiInputPathIsTheOneToFix() throws IOException {
    addSourceRoots("util-src", "grammars");
    myFixture.addFileToProject("util-src/com/example/MyUtil.java", UTIL);
    myFixture.addFileToProject("grammars/com/example/MyMixin.java", MIXIN);
    VirtualFile grammar = myFixture.addFileToProject("grammars/g.bnf", GRAMMAR_WITH_MIXIN.replace("{\n", "{\n  psiInputPath=\".\"\n")).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    myFixture.enableInspections(BnfInputPathInspection.class);

    List<HighlightInfo> reported = inputPathWarnings();
    assertEquals(String.valueOf(reported), 1, reported.size());
    applyInputPathFix(reported.get(0), "psiInputPath", "../util-src");
    assertTrue(myFixture.getFile().getText(), myFixture.getFile().getText().contains("psiInputPath=[\".\" \"../util-src\"]"));
    assertFalse(myFixture.getFile().getText(), myFixture.getFile().getText().contains(" inputPath="));
    assertEmpty(inputPathWarnings());
  }

  /** inputPath takes a list of folders; the lookup scope is their union. */
  public void testInputPathListIsTheUnionOfItsFolders() throws IOException {
    addSourceRoots("util-src", "mixin-src");
    myFixture.addFileToProject("util-src/com/example/MyUtil.java", UTIL);
    myFixture.addFileToProject("mixin-src/com/example/MyMixin.java", MIXIN);
    VirtualFile grammar = myFixture.addFileToProject(
      "grammars/g.bnf", GRAMMAR_WITH_MIXIN.replace("{\n", "{\n  inputPath=[\"../util-src\" \"../mixin-src\"]\n")).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    myFixture.enableInspections(BnfInputPathInspection.class);

    assertEmpty(inputPathWarnings());
  }

  public void testClassInsideInputPathIsNotReported() {
    myFixture.addFileToProject("grammars/com/example/MyUtil.java", UTIL);
    VirtualFile grammar = myFixture.addFileToProject("grammars/g.bnf", GRAMMAR).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    myFixture.enableInspections(BnfInputPathInspection.class);

    assertEmpty(inputPathWarnings());
  }

  /** The generator reports the class it cannot see as a warning, not in the generated code. */
  public void testGeneratorWarnsAboutClassOutsideInputPath() throws Exception {
    myFixture.addFileToProject("com/example/MyUtil.java", UTIL);
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", GRAMMAR);
    StringWriter generated = new StringWriter();
    OutputOpener opener = (className, file, bnf) -> new PrintWriter(generated);
    JavaParserGenerator generator = new JavaParserGenerator(bnfFile, "", "", opener, BnfPaths.resolve(bnfFile));

    String warnings = captureStdout(generator::generate);
    assertTrue(warnings, warnings.contains("psiImplUtilClass class com.example.MyUtil is outside the input path"));
    assertTrue(warnings, warnings.contains("Add the folder that holds it to psiInputPath (or inputPath)"));
    assertFalse("The warning must not reach the generated code", generated.toString().contains("outside the input path"));
  }

  /**
   * The extends chain and stubClass are looked up like mixin: a project base class outside the input
   * path loses its constructors and stub detection, so it is reported too.
   */
  public void testExtendsAndStubClassOutsideInputPathAreReported() throws Exception {
    myFixture.addFileToProject("com/example/MyBase.java", """
      package com.example;
      public class MyBase extends com.intellij.extapi.psi.ASTWrapperPsiElement {
        public MyBase(com.intellij.lang.ASTNode node) { super(node); }
      }
      """);
    myFixture.addFileToProject("com/example/MyStub.java", "package com.example;\npublic interface MyStub {}\n");
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      {
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
        extends="com.example.MyBase<?>"
      }
      root ::= item
      item ::= 'a' {stubClass="com.example.MyStub"}
      """);
    myFixture.configureFromExistingVirtualFile(bnfFile.getVirtualFile());
    myFixture.enableInspections(BnfInputPathInspection.class);
    assertEquals(List.of("\"com.example.MyBase<?>\"", "\"com.example.MyStub\""),
                 inputPathWarnings().stream().map(HighlightInfo::getText).toList());

    String warnings = captureStdout(() -> generate(bnfFile, BnfPaths.resolve(bnfFile)));
    assertTrue(warnings, warnings.contains("extends class com.example.MyBase is outside the input path"));
    assertTrue(warnings, warnings.contains("stubClass class com.example.MyStub is outside the input path"));
  }

  /**
   * The input path bounds the project sources only: classes of the libraries, such as the IntelliJ
   * SDK, resolve wherever the input path points, in the editor and for generation alike.
   */
  public void testLibraryClassesResolveWithinTheInputPath() throws Exception {
    addLibraryJarOf(ASTWrapperPsiElement.class);
    myFixture.configureByText("g.bnf", "{ extends=\"com.intellij.extapi.psi.AST<caret>WrapperPsiElement\" }\nroot ::= 'a'");
    PsiReference reference = myFixture.getFile().findReferenceAt(myFixture.getCaretOffset());
    assertNotNull(reference);
    assertInstanceOf(reference.resolve(), PsiClass.class);

    BnfPathsResolution paths = BnfPaths.resolve((BnfFile)myFixture.getFile());
    for (KnownAttribute<?> attribute : List.of(KnownAttribute.EXTENDS, KnownAttribute.PARSER_UTIL_CLASS)) {
      JavaHelper helper = PsiHelperFactory.getInstance(getProject()).getInstance(paths, attribute);
      Object found = helper.findClass(ASTWrapperPsiElement.class.getName());
      assertTrue(attribute.getName() + ": " + found, found instanceof PsiClass);
    }
  }

  /**
   * An implements interface that only the class loader knows (no project library holds it) keeps
   * its visit method: the visitor must not take it for a non-public interface.
   */
  public void testVisitorKeepsClassLoaderOnlyInterface() throws Exception {
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      {
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
      }
      root ::= item
      item ::= 'a' {implements="com.intellij.psi.PsiNameIdentifierOwner"}
      """);
    String visitor = generate(bnfFile, BnfPaths.resolve(bnfFile)).get("com.example.psi.Visitor");
    assertNotNull(visitor);
    assertTrue(visitor, visitor.contains("visitPsiNameIdentifierOwner(o);"));
  }

  /**
   * Grammar-Kit's own grammars live in {@code <module>/grammars} and take their mixin, implements
   * and psiImplUtilClass classes from {@code <module>/src}: their {@code inputPath} must cover all of
   * them, or IDE generation would lose the PSI methods those classes provide.
   */
  public void testSelfGrammarsSeeAllTheirClasses() {
    String repo = addSelfGrammarRoots();
    myFixture.enableInspections(BnfInputPathInspection.class);
    for (String grammarPath : SELF_GRAMMARS) {
      VirtualFile grammar = LocalFileSystem.getInstance().findFileByPath(repo + "/" + grammarPath);
      assertNotNull(grammarPath, grammar);
      myFixture.configureFromExistingVirtualFile(grammar);
      assertEmpty(grammarPath, inputPathWarnings());
    }
  }

  /**
   * With the project layout of the repository, IDE generation of the own grammars bounded by their
   * input paths gives the same sources as the unbounded project-wide lookup of master.
   */
  public void testSelfGrammarsGenerateAsWithUnboundedLookup() throws Exception {
    String repo = addSelfGrammarRoots();
    for (String grammarPath : SELF_GRAMMARS) {
      VirtualFile grammar = LocalFileSystem.getInstance().findFileByPath(repo + "/" + grammarPath);
      assertNotNull(grammarPath, grammar);
      BnfFile bnfFile = (BnfFile)PsiManager.getInstance(getProject()).findFile(grammar);
      assertNotNull(grammarPath, bnfFile);
      BnfPathsResolution bounded = BnfPaths.resolve(bnfFile);
      // master: no input path, so every class is looked up in the whole project
      BnfPathsResolution unbounded = BnfPaths.resolveExplicit(Map.of(KnownAttribute.PARSER_OUTPUT_PATH, List.of(Path.of("/out"))));

      Map<String, String> expected = generate(bnfFile, unbounded);
      assertTrue(grammarPath + ": " + expected.keySet(), expected.size() > 10);
      assertEquals(grammarPath, expected, generate(bnfFile, bounded));
      // the module folder: src holds the mixin, implements and util classes, gen the PSI interfaces
      // generated before, which the visitor looks up too
      assertEquals(Path.of(grammar.getParent().getParent().getPath()), bounded.path(KnownAttribute.PSI_INPUT_PATH));
    }
  }

  /**
   * The input path bounds the classes the grammar names, not their supers: a mixin in scope whose
   * base class lives in another source root still reaches CompositePsiElement, so the PSI is
   * generated for a mixed AST as with the unbounded lookup.
   */
  public void testSuperClassOutsideInputPathIsWalked() throws Exception {
    addSourceRoots("grammars", "shared-src");
    addLibraryJarOf(CompositePsiElement.class);
    myFixture.addFileToProject("shared-src/shared/SharedBase.java", """
      package shared;
      public abstract class SharedBase extends com.intellij.psi.impl.source.tree.CompositePsiElement {
        protected SharedBase(com.intellij.psi.tree.IElementType type) { super(type); }
      }
      """);
    myFixture.addFileToProject("grammars/com/example/MyMixin.java", """
      package com.example;
      public abstract class MyMixin extends shared.SharedBase {
        public MyMixin(com.intellij.psi.tree.IElementType type) { super(type); }
      }
      """);
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      {
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
      }
      root ::= item
      item ::= 'a' {mixin="com.example.MyMixin"}
      """);
    BnfPathsResolution unbounded = BnfPaths.resolveExplicit(Map.of(KnownAttribute.PARSER_OUTPUT_PATH, List.of(Path.of("/out"))));
    Map<String, String> expected = generate(bnfFile, unbounded);
    String expectedImpl = expected.get("com.example.psi.impl.ItemImpl");
    assertTrue(expectedImpl, expectedImpl.contains("IElementType type"));
    assertEquals(expected, generate(bnfFile, BnfPaths.resolve(bnfFile)));
  }

  /** A grammar without extends and implements uses their defaults; a default is not a class the grammar names. */
  public void testDefaultExtendsAndImplementsAreNotReported() throws Exception {
    addSourceRoots("grammars", "platform-src");
    myFixture.addFileToProject("platform-src/com/intellij/psi/PsiElement.java", "package com.intellij.psi;\npublic interface PsiElement {}\n");
    myFixture.addFileToProject("platform-src/com/intellij/extapi/psi/ASTWrapperPsiElement.java",
                               "package com.intellij.extapi.psi;\npublic class ASTWrapperPsiElement implements com.intellij.psi.PsiElement {}\n");
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", """
      {
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
      }
      root ::= item
      item ::= 'a'
      """);
    String warnings = captureStdout(() -> generate(bnfFile, BnfPaths.resolve(bnfFile)));
    assertFalse(warnings, warnings.contains("is outside the input path"));
  }

  /** A psiImplUtilClass outside the input path is reported as such, not also as a class that does not exist. */
  public void testUtilClassOutsideInputPathIsNotReportedAsMissing() throws Exception {
    addSourceRoots("grammars", "util-src");
    myFixture.addFileToProject("util-src/com/example/MyUtil.java", UTIL);
    BnfFile bnfFile = (BnfFile)myFixture.addFileToProject("grammars/g.bnf", GRAMMAR);
    String warnings = captureStdout(() -> generate(bnfFile, BnfPaths.resolve(bnfFile)));
    assertTrue(warnings, warnings.contains("psiImplUtilClass class com.example.MyUtil is outside the input path"));
    assertFalse(warnings, warnings.contains("class not found"));
  }

  /** methods=[...] entries resolve in the psiInputPath scope, the one the generator takes the methods from. */
  public void testMethodsResolveInPsiInputPath() throws IOException {
    addSourceRoots("grammars", "psi-src");
    myFixture.addFileToProject("psi-src/com/example/MyUtil.java", UTIL);
    VirtualFile grammar = myFixture.addFileToProject("grammars/g.bnf", GRAMMAR.replace("{\n", "{\n  psiInputPath=\"../psi-src\"\n")).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    PsiFile file = myFixture.getFile();
    PsiReference reference = file.findReferenceAt(file.getText().indexOf("getName]"));
    assertInstanceOf(reference, PsiPolyVariantReference.class);
    ResolveResult[] targets = ((PsiPolyVariantReference)reference).multiResolve(false);
    assertEquals(1, targets.length);
    assertEquals("getName", ((PsiMethod)targets[0].getElement()).getName());
  }

  /**
   * The rule gutter icons point to the generated parser and PSI classes. They live in the output
   * folders, not in the input path: here in gen, next to the grammars folder.
   */
  public void testRuleLineMarkersFindGeneratedClassesInOutputFolders() throws IOException {
    addSourceRoots("grammars", "gen");
    myFixture.addFileToProject("gen/com/example/MyParser.java", """
      package com.example;
      public class MyParser {
        public static boolean item(Object b, int l) { return true; }
      }
      """);
    myFixture.addFileToProject("gen/com/example/psi/Item.java", "package com.example.psi;\npublic interface Item {}\n");
    myFixture.addFileToProject("gen/com/example/psi/impl/ItemImpl.java",
                               "package com.example.psi.impl;\npublic class ItemImpl implements com.example.psi.Item {}\n");
    VirtualFile grammar = myFixture.addFileToProject("grammars/g.bnf", """
      {
        parserClass="com.example.MyParser"
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
      }
      root ::= item
      item ::= 'a'
      """).getVirtualFile();
    myFixture.configureFromExistingVirtualFile(grammar);
    myFixture.doHighlighting();
    List<String> targets = new ArrayList<>();
    for (LineMarkerInfo<?> info : DaemonCodeAnalyzerImpl.getLineMarkers(myFixture.getEditor().getDocument(), getProject())) {
      if (!(info instanceof RelatedItemLineMarkerInfo<?> related)) continue;
      for (GotoRelatedItem item : related.createGotoRelatedItems()) {
        PsiElement element = item.getElement();
        targets.add(element instanceof PsiClass aClass ? aClass.getQualifiedName() :
                    element instanceof PsiMethod method ? method.getContainingClass().getQualifiedName() + "." + method.getName() :
                    String.valueOf(element));
      }
    }
    assertSameElements(targets, "com.example.MyParser.item", "com.example.psi.Item", "com.example.psi.impl.ItemImpl");
  }

  private static @NotNull Map<String, String> generate(@NotNull BnfFile bnfFile, @NotNull BnfPathsResolution paths) throws Exception {
    Map<String, StringWriter> generated = new TreeMap<>();
    OutputOpener opener = (className, file, bnf) -> new PrintWriter(generated.computeIfAbsent(className, k -> new StringWriter()));
    new JavaParserGenerator(bnfFile, "", "", opener, paths).generate();
    Map<String, String> result = new TreeMap<>();
    generated.forEach((className, text) -> result.put(className, text.toString()));
    return result;
  }

  /** Adds bnf-language and jflex-language of this repository, with their src and gen source roots, and returns the repository path. */
  private @NotNull String addSelfGrammarRoots() {
    String repo = FileUtil.toSystemIndependentName(new File("").getAbsolutePath());
    VfsRootAccess.allowRootAccess(getTestRootDisposable(), repo);
    for (String language : List.of("bnf-language", "jflex-language")) {
      VirtualFile content = LocalFileSystem.getInstance().refreshAndFindFileByPath(repo + "/" + language);
      assertNotNull(language, content);
      PsiTestUtil.addContentRoot(getModule(), content);
      PsiTestUtil.addSourceRoot(getModule(), content.findChild("src"));
      PsiTestUtil.addSourceRoot(getModule(), content.findChild("gen"));
    }
    return repo;
  }

  /** Adds a library with a jar that holds the class files of {@code classes}. */
  private void addLibraryJarOf(@NotNull Class<?> @NotNull ... classes) throws IOException {
    File jar = new File(FileUtil.createTempDirectory("bnf-lib", null), "lib.jar");
    try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
      for (Class<?> aClass : classes) {
        String entry = aClass.getName().replace('.', '/') + ".class";
        out.putNextEntry(new JarEntry(entry));
        try (InputStream in = aClass.getClassLoader().getResourceAsStream(entry)) {
          assertNotNull(entry, in);
          in.transferTo(out);
        }
        out.closeEntry();
      }
    }
    PsiTestUtil.addLibrary(getModule(), "lib", jar.getParent(), jar.getName());
  }

  /** Makes each folder of the project root a source root, so that the package of a class there matches its folder. */
  private void addSourceRoots(@NotNull String @NotNull ... folders) throws IOException {
    for (String folder : folders) {
      PsiTestUtil.addSourceRoot(getModule(), myFixture.getTempDirFixture().findOrCreateDir(folder));
    }
  }

  /** Applies the input-path fix of {@code problem} that names {@code attribute} and {@code folder}. */
  private void applyInputPathFix(@NotNull HighlightInfo problem, @NotNull String attribute, @NotNull String folder) {
    myFixture.getEditor().getCaretModel().moveToOffset(problem.getStartOffset() + 1);
    List<IntentionAction> fixes = myFixture.getAvailableIntentions().stream()
      .filter(action -> action.getText().contains(" " + attribute + " ") || action.getText().endsWith(" " + attribute))
      .filter(action -> action.getText().contains("\"" + folder + "\""))
      .toList();
    assertEquals(String.valueOf(fixes), 1, fixes.size());
    myFixture.launchAction(fixes.get(0));
  }

  private @NotNull List<HighlightInfo> inputPathWarnings() {
    return myFixture.doHighlighting().stream()
      .filter(info -> info.getDescription() != null && info.getDescription().contains("is outside the input path"))
      .toList();
  }

  private static @NotNull String captureStdout(@NotNull ThrowingRunnable runnable) throws Exception {
    PrintStream original = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      runnable.run();
    }
    finally {
      System.setOut(original);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }

  private interface ThrowingRunnable {
    void run() throws Exception;
  }
}
