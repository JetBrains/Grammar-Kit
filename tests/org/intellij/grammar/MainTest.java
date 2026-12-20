/*
 * Copyright 2011-2025 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar;

import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.io.FileUtilRt;
import junit.framework.TestCase;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Runs in an isolated JVM (via the {@code testMain} Gradle task) so that
 * {@link LightPsi} is initialized fresh by {@link Main#run} itself, exactly
 * as it is in the real CLI scenario.
 */
public class MainTest extends TestCase {

  private ByteArrayOutputStream capturedOut;
  private ByteArrayOutputStream capturedErr;
  private PrintStream originalOut;
  private PrintStream originalErr;

  @Override
  protected void setUp() throws Exception {
    super.setUp();

    capturedOut = new ByteArrayOutputStream();
    capturedErr = new ByteArrayOutputStream();
    originalOut = System.out;
    originalErr = System.err;
    System.setOut(new PrintStream(capturedOut));
    System.setErr(new PrintStream(capturedErr));
  }

  @Override
  protected void tearDown() throws Exception {
    System.setOut(originalOut);
    System.setErr(originalErr);
    super.tearDown();
  }

  public void testRunNoArgs() {
    assertEquals(0, Main.run(new String[]{}));
    assertContains(stdOut(), "Usage:");
  }

  public void testRunOneArg() {
    assertEquals(0, Main.run(new String[]{"someDir"}));
    assertContains(stdOut(), "Usage:");
  }

  public void testRunOutputDirIsFile() throws Exception {
    File tempFile = FileUtilRt.createTempFile("main-test", ".txt", true);
    assertEquals(0, Main.run(new String[]{tempFile.getAbsolutePath(), "Grammar.bnf"}));
    assertContains(stdOut(), "Output directory not found:");
  }

  public void testRunGrammarDirNotFound() throws Exception {
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    assertEquals(1, Main.run(new String[]{output.getAbsolutePath(), "/nonexistent-dir-xyz/Grammar.bnf"}));
    assertContains(stdErr(), "Grammar directory not found:");
  }

  public void testRunCreatesOutputDirectoryIfAbsent() throws Exception {
    File tempBase = FileUtilRt.createTempDirectory("main-test-base", null, true);
    File subdir = new File(tempBase, "generated");
    assertFalse(subdir.exists());

    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{subdir.getAbsolutePath(), inputDir + "/Grammar.bnf"}));
    assertTrue(subdir.exists() && subdir.isDirectory());
  }

  public void testRunSuccessfulGeneration() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));
    File[] generated = output.listFiles();
    assertNotNull(generated);
    assertTrue("Expected generated files in output dir", generated.length > 0);
    assertContains(stdOut(), "Grammar.bnf");
    assertContains(stdOut(), "parser generated to");
  }

  public void testRunWildcardGeneratesMultipleParsers() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "A.bnf"),
                         "{ parser-class=\"com.example.AParser\" }\nroot ::= 'a'");
    FileUtil.writeToFile(new File(inputDir, "B.bnf"),
                         "{ parser-class=\"com.example.BParser\" }\nroot ::= 'b'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/*.bnf"}));
    assertContains(stdOut(), "A.bnf");
    assertContains(stdOut(), "B.bnf");
  }

  /**
   * GitHub #468: a CRLF grammar used to leave a stray {@code \r} at the end of every
   * {@code // rule expression} comment line, which showed up as an extra blank line in the diff.
   * The generated output must be pure LF no matter the grammar's or the host's line separators.
   */
  public void testRunCrlfGrammarGeneratesLfOnlyOutput() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    String grammar = """
      { parserClass="com.example.TestParser" }
      root ::= first |
          second |
          third
      first ::= 'a'
      second ::= 'b'
      third ::= 'c'
      """;
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), grammar.replace("\n", "\r\n"));

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));

    File parser = findFile(output, "TestParser.java");
    assertNotNull("Expected TestParser.java under " + output, parser);
    String text = FileUtil.loadFile(parser);
    assertContains(text, "// first |");
    assertFalse("Carriage return in generated " + parser.getName(), text.indexOf('\r') >= 0);
  }

  /**
   * A {@code classHeader} pointing at a CRLF file used to leak the same stray {@code \r} into
   * every header line of every generated file - this path never goes through PSI.
   */
  public void testRunCrlfClassHeaderFileGeneratesLfOnlyOutput() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    Files.write(new File(inputDir, "header.txt").toPath(),
                "// first header line \u00ab\r\n// second header line\r\n".getBytes(StandardCharsets.UTF_8));
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parserClass=\"com.example.TestParser\" classHeader=\"header.txt\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));

    File parser = findFile(output, "TestParser.java");
    assertNotNull("Expected TestParser.java under " + output, parser);
    String text = new String(Files.readAllBytes(parser.toPath()), StandardCharsets.UTF_8);
    assertContains(text, "// first header line \u00ab\n// second header line\n");
    assertFalse("Carriage return in generated " + parser.getName(), text.indexOf('\r') >= 0);
  }

  /**
   * Both ends of a standalone run are UTF-8: the grammar is decoded as UTF-8 and the generated
   * files are encoded as UTF-8, so non-ASCII content does not depend on the JVM default charset
   * (which is the platform encoding below JDK 18, and follows {@code -Dfile.encoding} above it).
   */
  public void testRunNonAsciiGrammarRoundTripsAsUtf8() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    File grammarFile = new File(inputDir, "Grammar.bnf");
    String grammar = """
      { parserClass="com.example.TestParser" }
      root ::= '\u00ab' | '\u00bb'
      """;
    Files.write(grammarFile.toPath(), grammar.getBytes(StandardCharsets.UTF_8));

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));

    File parser = findFile(output, "TestParser.java");
    assertNotNull("Expected TestParser.java under " + output, parser);
    String text = new String(Files.readAllBytes(parser.toPath()), StandardCharsets.UTF_8);
    assertContains(text, "\u00ab");
    assertContains(text, "\u00bb");
    // "\u00c2" is what a UTF-8 grammar decoded as a single-byte charset turns "\u00ab" into
    assertFalse("Grammar decoded with the wrong charset:\n" + text, text.contains("\u00c2"));
  }

  public void testRunAcceptsHostSeparatorPaths() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parserClass=\"com.example.TestParser\" }\nroot ::= 'x'");

    // on Windows this is a backslash path, which File.separator-only splitting handled, while the
    // forward-slash form the other tests use - and that build scripts produce - did not
    String grammar = inputDir.getPath() + File.separator + "Grammar.bnf";
    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), grammar}));
    assertNotNull("Expected TestParser.java under " + output, findFile(output, "TestParser.java"));
  }

  public void testRunWildcardProcessesGrammarsInStableOrder() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "B.bnf"), "{ parserClass=\"com.example.BParser\" }\nroot ::= 'b'");
    FileUtil.writeToFile(new File(inputDir, "A.bnf"), "{ parserClass=\"com.example.AParser\" }\nroot ::= 'a'");
    FileUtil.writeToFile(new File(inputDir, "C.bnf"), "{ parserClass=\"com.example.CParser\" }\nroot ::= 'c'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/*.bnf"}));

    String out = stdOut();
    int a = out.indexOf("A.bnf"), b = out.indexOf("B.bnf"), c = out.indexOf("C.bnf");
    // all three must actually be there: a missing grammar reports -1, which would satisfy a bare
    // a < b < c comparison
    assertTrue("Not every grammar was processed:\n" + out, a >= 0 && b >= 0 && c >= 0);
    assertTrue("Grammars not processed in name order:\n" + out, a < b && b < c);
  }

  public void testRunRootRelativePathResolvesToFilesystemRoot() {
    // "/Grammar.bnf" leaves an empty directory part, which used to resolve to the working
    // directory; the run must look at the filesystem root instead (and find nothing there)
    File output = new File(FileUtilRt.getTempDirectory(), "main-test-root-out");
    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), File.separator + "NoSuchGrammar.bnf"}));
    assertContains(stdOut(), "No grammars matching 'NoSuchGrammar.bnf' found in: " + File.separator);
  }

  /**
   * A grammar carrying a byte order mark is decoded by that mark, not by the UTF-8 default, and
   * the mark itself does not survive into the generated sources.
   */
  public void testRunBomGrammarsAreDecodedByTheirBom() throws Exception {
    String grammar = """
      { parserClass="com.example.TestParser" }
      root ::= '\u00ab' | '\u00bb'
      """;
    assertBomGrammarGenerates(grammar, StandardCharsets.UTF_8, new byte[]{(byte)0xEF, (byte)0xBB, (byte)0xBF});
    assertBomGrammarGenerates(grammar, StandardCharsets.UTF_16LE, new byte[]{(byte)0xFF, (byte)0xFE});
    assertBomGrammarGenerates(grammar, StandardCharsets.UTF_16BE, new byte[]{(byte)0xFE, (byte)0xFF});
  }

  private void assertBomGrammarGenerates(String grammar, java.nio.charset.Charset charset, byte[] bom) throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    byte[] body = grammar.getBytes(charset);
    byte[] all = new byte[bom.length + body.length];
    System.arraycopy(bom, 0, all, 0, bom.length);
    System.arraycopy(body, 0, all, bom.length, body.length);
    Files.write(new File(inputDir, "Grammar.bnf").toPath(), all);

    assertEquals(charset.name(), 0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));

    File parser = findFile(output, "TestParser.java");
    assertNotNull(charset + ": expected TestParser.java under " + output, parser);
    String text = new String(Files.readAllBytes(parser.toPath()), StandardCharsets.UTF_8);
    assertContains(text, "\u00ab");
    assertFalse(charset + ": byte order mark survived into the output", text.contains("\uFEFF"));
  }

  /** The same for a {@code classHeader} file, whose text is copied into every generated file. */
  public void testRunBomClassHeaderFileDropsTheMark() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    Files.write(new File(inputDir, "header.txt").toPath(),
                ("\uFEFF// header \u00ab\n").getBytes(StandardCharsets.UTF_8));
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parserClass=\"com.example.TestParser\" classHeader=\"header.txt\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));

    File parser = findFile(output, "TestParser.java");
    assertNotNull("Expected TestParser.java under " + output, parser);
    String text = new String(Files.readAllBytes(parser.toPath()), StandardCharsets.UTF_8);
    assertTrue("Header not at the very start of:\n" + text, text.startsWith("// header \u00ab\n"));
  }

  private static File findFile(File dir, String name) {
    File[] children = dir.listFiles();
    if (children == null) return null;
    for (File child : children) {
      File found = child.isDirectory() ? findFile(child, name) : name.equals(child.getName()) ? child : null;
      if (found != null) return found;
    }
    return null;
  }

  public void testLegacyFormEmitsDeprecationWarning() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));
    assertContains(stdErr(), "deprecated");
    assertContains(stdErr(), "--parser-output");
  }

  public void testNewFormParserOutputFlag() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\" }\nroot ::= 'x'");

    assertEquals(0, Main.run(new String[]{
      inputDir + "/Grammar.bnf", "--parser-output", output.getAbsolutePath()}));
    File[] generated = output.listFiles();
    assertNotNull(generated);
    assertTrue("Expected generated files in output dir", generated.length > 0);
    assertEquals("New form must not emit deprecation warning, got: " + stdErr(), "", stdErr());
  }

  public void testNewFormRejectsMultiplePositionals() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "A.bnf"), "{ parser-class=\"a.A\" }\nroot ::= 'a'");
    FileUtil.writeToFile(new File(inputDir, "B.bnf"), "{ parser-class=\"b.B\" }\nroot ::= 'b'");

    int rc = Main.run(new String[]{
      inputDir + "/A.bnf", inputDir + "/B.bnf", "--parser-output", output.getAbsolutePath()});
    assertEquals(1, rc);
    assertContains(stdErr(), "exactly one grammar file");
  }

  public void testConflictWarnsByDefault() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File cliOut = FileUtilRt.createTempDirectory("main-test-cli", null, true);
    File grammarOut = FileUtilRt.createTempDirectory("main-test-gram", null, true);
    String grammarPath = grammarOut.getAbsolutePath().replace("\\", "\\\\");
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\"\n" +
                         "  parserOutputPath=\"" + grammarPath + "\" }\nroot ::= 'x'");

    int rc = Main.run(new String[]{
      inputDir + "/Grammar.bnf", "--parser-output", cliOut.getAbsolutePath()});
    assertEquals(0, rc);
    assertContains(stdErr(), "warning:");
    assertContains(stdErr(), "parserOutputPath");
    assertContains(stdErr(), "overrides");

    File[] cliGenerated = cliOut.listFiles();
    assertNotNull(cliGenerated);
    assertTrue("CLI value should win on conflict", cliGenerated.length > 0);
  }

  public void testConflictFailsInStrictMode() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File cliOut = FileUtilRt.createTempDirectory("main-test-cli", null, true);
    File grammarOut = FileUtilRt.createTempDirectory("main-test-gram", null, true);
    String grammarPath = grammarOut.getAbsolutePath().replace("\\", "\\\\");
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\"\n" +
                         "  parserOutputPath=\"" + grammarPath + "\" }\nroot ::= 'x'");

    int rc = Main.run(new String[]{
      inputDir + "/Grammar.bnf", "--parser-output", cliOut.getAbsolutePath(), "--strict-paths"});
    assertEquals(1, rc);
    assertContains(stdErr(), "error:");
    assertContains(stdErr(), "parserOutputPath");
  }

  public void testNonConflictingCliFlagPassesSilently() throws Exception {
    // CLI sets parserOutputPath; grammar sets only psiOutputDir at a different dir.
    // No conflict, no warning. Cascade derives etHolder from grammar's psi.
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File cliOut = FileUtilRt.createTempDirectory("main-test-cli", null, true);
    File psiOut = FileUtilRt.createTempDirectory("main-test-psi", null, true);
    String psiPath = psiOut.getAbsolutePath().replace("\\", "\\\\");
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parser-class=\"com.example.TestParser\"\n" +
                         "  psiOutputDir=\"" + psiPath + "\" }\nroot ::= 'x'");

    int rc = Main.run(new String[]{
      inputDir + "/Grammar.bnf", "--parser-output", cliOut.getAbsolutePath()});
    assertEquals(0, rc);
    assertEquals("No conflict expected, got stderr: " + stdErr(), "", stdErr());
  }

  /**
   * A grammar given by a relative path and a flag that names the same directory as the grammar's
   * own {@code parserOutputPath} are not a conflict: both sides compare as absolute paths.
   */
  public void testRelativeGrammarPathAgreesWithEqualFlagInStrictMode() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = new File(inputDir, "gen");
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parserClass=\"com.example.TestParser\"\n" +
                         "  parserOutputPath=\"gen\" }\nroot ::= 'x'");
    Path relativeGrammar = Path.of("").toAbsolutePath().relativize(inputDir.toPath().toAbsolutePath()).resolve("Grammar.bnf");
    assertFalse(relativeGrammar.isAbsolute());

    int rc = Main.run(new String[]{
      relativeGrammar.toString(), "--parser-output", output.getAbsolutePath(), "--strict-paths"});
    assertFalse("No conflict expected, got stderr: " + stdErr(), stdErr().contains("parserOutputPath"));
    assertEquals("stderr: " + stdErr(), 0, rc);
    assertNotNull("Expected TestParser.java under " + output, findFile(output, "TestParser.java"));
  }

  /** The new form with no parser output, neither from a flag nor from the grammar, is a usage error. */
  public void testNewFormWithoutParserOutputIsUsageError() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"),
                         "{ parserClass=\"com.example.TestParser\" }\nroot ::= 'x'");

    int rc = Main.run(new String[]{inputDir + "/Grammar.bnf"});
    assertContains(stdErr(), "--parser-output");
    assertContains(stdOut(), "Usage:");
    assertFalse("Unexpected stack trace:\n" + stdErr(), stdErr().contains("Exception"));
    assertEquals(1, rc);
    assertNull("Nothing must be generated", findFile(inputDir, "TestParser.java"));
  }

  private static final String PSI_GRAMMAR = """
    { parserClass="com.example.TestParser"
      elementTypeHolderClass="com.example.TestTypes"
      psiPackage="com.example.psi"
      psiImplPackage="com.example.psi.impl"
      %s }
    root ::= item
    item ::= 'x'
    """;

  /** psiOutputDir, relative to the grammar file's folder, routes the PSI and the IElementType holder in Java mode. */
  public void testPsiOutputDirRoutesPsiRelativeToGrammar() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), PSI_GRAMMAR.formatted("psiOutputDir=\"psi\""));

    assertEquals(0, Main.run(new String[]{inputDir + "/Grammar.bnf", "--parser-output", output.getAbsolutePath()}));
    File psiDir = new File(inputDir, "psi");
    assertNotNull("Expected TestParser.java under " + output, findFile(output, "TestParser.java"));
    assertNotNull("Expected Item.java under " + psiDir, findFile(psiDir, "Item.java"));
    assertNotNull("Expected TestTypes.java under " + psiDir, findFile(psiDir, "TestTypes.java"));
    assertNull("PSI must not go to the parser dir", findFile(output, "Item.java"));
  }

  /** The deprecated psiOutputPath is ignored by the CLI, with a warning that points to psiOutputDir. */
  public void testPsiOutputPathIsIgnoredWithWarning() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), PSI_GRAMMAR.formatted("psiOutputPath=\"psi\""));

    assertEquals(0, Main.run(new String[]{inputDir + "/Grammar.bnf", "--parser-output", output.getAbsolutePath()}));
    assertContains(stdErr(), "psiOutputPath is deprecated");
    assertContains(stdErr(), "psiOutputDir");
    assertNotNull("Expected Item.java under " + output, findFile(output, "Item.java"));
    assertNotNull("Expected TestTypes.java under " + output, findFile(output, "TestTypes.java"));
    assertFalse("psiOutputPath must not create a PSI dir", new File(inputDir, "psi").exists());
  }

  /**
   * Legacy form: {@code <output-dir>} receives every artifact, as on master, also when the grammar sets
   * psiOutputDir. The Gradle Grammar-Kit plugin calls this form with its own target folder.
   */
  public void testLegacyOutputDirReceivesEveryOutput() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), PSI_GRAMMAR.formatted("psiOutputDir=\"psi\""));

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));
    assertContains(stdErr(), "warning: psiOutputDir: CLI value '" + output.toPath().toAbsolutePath().normalize() + "' overrides grammar value");
    assertNotNull("Expected TestParser.java under " + output, findFile(output, "TestParser.java"));
    assertNotNull("Expected Item.java under " + output, findFile(output, "Item.java"));
    assertNotNull("Expected TestTypes.java under " + output, findFile(output, "TestTypes.java"));
    assertFalse("Nothing must go to the grammar's psiOutputDir", new File(inputDir, "psi").exists());
  }

  /** Legacy form: {@code <output-dir>} wins over a parserOutputPath set in the grammar, with the conflict warning of --parser-output. */
  public void testLegacyOutputDirOverridesGrammarParserOutputPath() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), PSI_GRAMMAR.formatted("parserOutputPath=\"gen\""));

    assertEquals(0, Main.run(new String[]{output.getAbsolutePath(), inputDir + "/Grammar.bnf"}));
    assertContains(stdErr(), "warning: parserOutputPath: CLI value '" + output.toPath().toAbsolutePath().normalize() + "' overrides grammar value");
    assertNotNull("Expected TestParser.java under " + output, findFile(output, "TestParser.java"));
    assertNotNull("Expected Item.java under " + output, findFile(output, "Item.java"));
    assertFalse("Nothing must go to the grammar's parserOutputPath", new File(inputDir, "gen").exists());
  }

  /** --input-path and --psi-input are repeatable: every occurrence adds a folder, in order. */
  public void testInputFlagsAreRepeatable() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    Path a = new File(inputDir, "a").toPath().toAbsolutePath().normalize();
    Path b = new File(inputDir, "b").toPath().toAbsolutePath().normalize();
    CliArgs args = CliArgs.parse(new String[]{
      inputDir + "/Grammar.bnf", "--input-path", a.toString(), "--psi-input", a.toString(), "--input-path", b.toString(),
      "--psi-input", b.toString(), "--parser-output", inputDir.getPath()}, System.out, System.err);
    assertEquals(List.of(a, b), args.paths().get(KnownAttribute.INPUT_PATH));
    assertEquals(List.of(a, b), args.paths().get(KnownAttribute.PSI_INPUT_PATH));
  }

  /** The folders of a repeated input flag replace the grammar's input path as a whole, with one conflict warning. */
  public void testRepeatedInputFlagOverridesGrammarInputPath() throws Exception {
    File inputDir = FileUtilRt.createTempDirectory("main-test-in", null, true);
    File output = FileUtilRt.createTempDirectory("main-test-out", null, true);
    FileUtil.writeToFile(new File(inputDir, "Grammar.bnf"), PSI_GRAMMAR.formatted("psiInputPath=\"src\""));
    Path a = new File(inputDir, "a").toPath().toAbsolutePath().normalize();
    Path b = new File(inputDir, "b").toPath().toAbsolutePath().normalize();

    assertEquals(0, Main.run(new String[]{inputDir + "/Grammar.bnf", "--parser-output", output.getAbsolutePath(),
      "--psi-input", a.toString(), "--psi-input", b.toString()}));
    assertContains(stdErr(), "warning: psiInputPath: CLI value '" + List.of(a, b) + "' overrides grammar value '" +
                             inputDir.toPath().toAbsolutePath().normalize().resolve("src") + "'");
  }

  private String stdOut() { return capturedOut.toString(); }
  private String stdErr() { return capturedErr.toString(); }

  private static void assertContains(String text, String substring) {
    assertTrue("Expected <" + substring + "> in:\n" + text, text.contains(substring));
  }
}
