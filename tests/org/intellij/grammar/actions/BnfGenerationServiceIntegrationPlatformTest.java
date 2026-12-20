/*
 * Copyright 2011-2025 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.actions;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;
import org.intellij.grammar.generator.batch.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.jps.model.java.JavaSourceRootType;
import org.jetbrains.jps.model.java.JpsJavaExtensionService;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Integration test verifying that {@link BnfGenerationService#prepareGenerationContext} and
 * {@link BnfGenerationService#generateInBatch} work end-to-end.
 *
 * <p>Uses {@link JavaCodeInsightFixtureTestCase} (JUnit4, heavy fixture) so the project is backed
 * by a real local filesystem, which is required by the generator when writing output files.
 */
public class BnfGenerationServiceIntegrationPlatformTest extends JavaCodeInsightFixtureTestCase {
  private static final String BNF_CONTENT =
    """
      {
        parserClass="com.example.TestParser"
        psiPackage=""
        psiImplPackage=""
      }
      root ::= 'x'
      """;

  @Override
  protected boolean runInDispatchThread() {
    return false;
  }

  public void testPrepareContextAndGenerateInBatch() throws Exception {
    VirtualFile bnfFile = myFixture.configureByText("Grammar.bnf", BNF_CONTENT).getVirtualFile();

    BatchGenerationContext context = WriteAction.computeAndWait(
      () -> BnfGenerationService.prepareGenerationContext(getProject(), List.of(bnfFile))
    );

    assertNotNull("prepareGenerationContext must resolve a target directory for the BNF file",
                  context.rootMap().get(bnfFile));

    List<VirtualFile> generatedFiles = new ArrayList<>();
    List<VirtualFile> failedFiles = new ArrayList<>();

    BatchGenerationResult result = BnfGenerationService.generateInBatch(
      context,
      new GenerationListener() {
        @Override
        public void onGrammarGenerated(@NotNull VirtualFile f, @NotNull SingleGrammarGenerationReport r) {
          generatedFiles.add(f);
        }

        @Override
        public void onGenerationFailed(@NotNull VirtualFile f, @NotNull Exception ex) {
          failedFiles.add(f);
        }
      }
    );

    assertTrue("Generation should not fail, but got: " + failedFiles, failedFiles.isEmpty());
    assertEquals(List.of(bnfFile), generatedFiles);
    assertEquals(1, result.filesProcessed());
    assertFalse("Generator must write at least one file", result.files().isEmpty());
    assertTrue("Generator must write some bytes", result.totalWritten() > 0);
  }

  /**
   * Each output folder strips its own package prefix: PSI generated to a source root with the
   * package prefix {@code com.example} lands in {@code psi}, not in {@code com/example/psi}, while
   * the parser goes to a root without a prefix.
   */
  public void testPsiOutputDirUsesThePackagePrefixOfItsSourceRoot() throws Exception {
    VirtualFile psiRoot = myFixture.getTempDirFixture().findOrCreateDir("psi-src");
    PsiTestUtil.addSourceRoot(getModule(), psiRoot, JavaSourceRootType.SOURCE,
                              JpsJavaExtensionService.getInstance().createSourceRootProperties("com.example"));
    VirtualFile bnfFile = myFixture.configureByText("Grammar.bnf", """
      {
        parserClass="com.example.TestParser"
        psiPackage="com.example.psi"
        psiImplPackage="com.example.psi.impl"
        psiOutputDir="psi-src"
      }
      root ::= item
      item ::= 'x'
      """).getVirtualFile();

    BatchGenerationContext context = WriteAction.computeAndWait(
      () -> BnfGenerationService.prepareGenerationContext(getProject(), List.of(bnfFile))
    );
    List<Exception> failures = new ArrayList<>();
    BnfGenerationService.generateInBatch(context, new GenerationListener() {
      @Override
      public void onGenerationFailed(@NotNull VirtualFile f, @NotNull Exception ex) {
        failures.add(ex);
      }
    });
    assertEmpty(failures);

    File psiDir = new File(psiRoot.getPath());
    assertTrue("Expected PSI in " + psiDir + "/psi", new File(psiDir, "psi/Item.java").isFile());
    assertTrue("Expected PSI in " + psiDir + "/psi/impl", new File(psiDir, "psi/impl/ItemImpl.java").isFile());
    assertFalse("The prefix of the PSI root must be stripped", new File(psiDir, "com").exists());
    File parserDir = new File(bnfFile.getParent().getPath());
    assertTrue("Expected the parser in " + parserDir + "/com/example", new File(parserDir, "com/example/TestParser.java").isFile());
  }

  /**
   * An output folder that cannot be created stops generation with an error notification, as the
   * target-folder lookup did before the path attributes; it is not dropped without a word.
   */
  public void testOutputFolderThatCannotBeCreatedIsReported() throws Exception {
    myFixture.addFileToProject("blocker", "a file where the parser folder should be");
    VirtualFile bnfFile = myFixture.addFileToProject("Grammar.bnf", BNF_CONTENT.replace("{\n", "{\n  parserOutputPath=\"blocker/gen\"\n"))
      .getVirtualFile();
    List<Notification> notifications = new ArrayList<>();
    getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
      @Override
      public void notify(@NotNull Notification notification) {
        notifications.add(notification);
      }
    });

    ProcessCanceledException canceled = null;
    try {
      WriteAction.computeAndWait(() -> BnfGenerationService.prepareGenerationContext(getProject(), List.of(bnfFile)));
    }
    catch (ProcessCanceledException e) {
      canceled = e;
    }
    assertEquals(String.valueOf(notifications), 1, notifications.size());
    assertEquals(NotificationType.ERROR, notifications.get(0).getType());
    assertEquals("Grammar.bnf", notifications.get(0).getTitle());
    assertTrue(notifications.get(0).getContent(), notifications.get(0).getContent().contains("blocker"));
    assertNotNull("Generation must stop", canceled);
  }
}
