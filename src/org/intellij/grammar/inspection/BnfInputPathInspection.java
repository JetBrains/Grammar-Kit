/*
 * Copyright 2011-2026 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.inspection;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.containers.ContainerUtil;
import org.intellij.grammar.BnfPaths;
import org.intellij.grammar.GrammarKitBundle;
import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.generator.java.JavaNames;
import org.intellij.grammar.java.PsiHelperFactory;
import org.intellij.grammar.psi.*;
import org.intellij.grammar.psi.impl.BnfElementFactory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.intellij.grammar.psi.BnfAttributes.getRootAttribute;

/**
 * Reports a {@code mixin}, {@code extends}, {@code stubClass}, {@code implements} or
 * {@code psiImplUtilClass} class that is in the project but outside the {@code inputPath} /
 * {@code psiInputPath} scope of the grammar. The generator does not see such a class, so it
 * silently drops the PSI methods, constructors or stub type it would take from it. The fix adds
 * the source root of the class, relative to the grammar, to the input path.
 */
final class BnfInputPathInspection extends LocalInspectionTool {
  @Override
  public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder,
                                                 boolean isOnTheFly,
                                                 @NotNull LocalInspectionToolSession session) {
    return new BnfVisitor<Void>() {
      @Override
      public Void visitStringLiteralExpression(@NotNull BnfStringLiteralExpression o) {
        PsiElement parent = o.getParent();
        if (!(parent instanceof BnfAttr) && !(parent instanceof BnfListEntry)) return null;
        BnfAttr attr = PsiTreeUtil.getParentOfType(o, BnfAttr.class);
        KnownAttribute<?> attribute = attr == null ? null : KnownAttribute.getCompatibleAttribute(attr.getName());
        if (attribute == null || !BnfPaths.INPUT_FOR.containsKey(attribute)) return null;
        String value = BnfAttributes.getLiteralValue(o);
        // a name without a dot is a rule (extends=rule) or a class of the default package
        if (StringUtil.isEmpty(value) || !value.contains(".")) return null;
        String className = JavaNames.getRawClassName(value);
        if (!(o.getContainingFile() instanceof BnfFile bnfFile)) return null;
        PsiHelperFactory factory = PsiHelperFactory.getInstance(o.getProject());
        VirtualFile root = factory.findClassRootOutsideScope(BnfPaths.resolve(bnfFile), attribute, className);
        if (root == null) return null;

        // psiInputPath bounds these attributes when it is set; otherwise inputPath does
        KnownAttribute<?> inputAttribute = !getRootAttribute(bnfFile, KnownAttribute.PSI_INPUT_PATH).isEmpty()
                                           ? KnownAttribute.PSI_INPUT_PATH : KnownAttribute.INPUT_PATH;
        String relativePath = relativeToGrammar(bnfFile, root);
        LocalQuickFix[] fixes = relativePath == null ? LocalQuickFix.EMPTY_ARRAY
                                                     : new LocalQuickFix[]{new AddInputPathFix(inputAttribute.getName(), relativePath)};
        holder.registerProblem(o, GrammarKitBundle.message("inspection.message.class.outside.input.path",
                                                           className, inputAttribute.getName()), fixes);
        return null;
      }
    };
  }

  private static @Nullable String relativeToGrammar(@NotNull BnfFile bnfFile, @NotNull VirtualFile root) {
    VirtualFile bnfVf = bnfFile.getOriginalFile().getVirtualFile();
    VirtualFile bnfParent = bnfVf == null ? null : bnfVf.getParent();
    if (bnfParent == null) return null;
    try {
      Path relative = Path.of(bnfParent.getPath()).relativize(Path.of(root.getPath()));
      String text = FileUtil.toSystemIndependentName(relative.toString());
      return text.isEmpty() ? "." : text;
    }
    catch (IllegalArgumentException e) {
      // InvalidPathException included: no relative form, e.g. another drive or file system
      return null;
    }
  }

  /**
   * Adds the folder of the class to the input path, keeping the folders it already holds: other
   * classes may come from them. An unset {@code inputPath} stands for the grammar's folder, so
   * {@code "."} is kept too.
   */
  private static final class AddInputPathFix implements LocalQuickFix {
    private final String myAttributeName;
    private final String myValue;

    AddInputPathFix(@NotNull String attributeName, @NotNull String value) {
      myAttributeName = attributeName;
      myValue = value;
    }

    @Override
    public @NotNull String getName() {
      return GrammarKitBundle.message("intention.name.add.input.path", myAttributeName, myValue);
    }

    @Override
    public @NotNull String getFamilyName() {
      return GrammarKitBundle.message("intention.family.name.add.input.path");
    }

    @Override
    public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
      if (!(descriptor.getPsiElement().getContainingFile() instanceof BnfFile bnfFile)) return;
      BnfAttrs attrs = ContainerUtil.getFirstItem(bnfFile.getAttributes());
      BnfAttr existing = attrs == null ? null : ContainerUtil.find(
        attrs.getAttrList(), attr -> myAttributeName.equals(attr.getName()) && attr.getAttrPattern() == null);
      List<String> values = new ArrayList<>();
      if (existing == null) {
        values.add(".");
      }
      else {
        Object value = BnfAttributes.getAttributeValue(existing.getExpression());
        if (value instanceof String s) values.add(s);
        else if (value instanceof KnownAttribute.ListValue list) values.addAll(list.asStrings());
      }
      if (!values.contains(myValue)) values.add(myValue);
      String text = myAttributeName + "=[" + StringUtil.join(values, v -> "\"" + StringUtil.escapeStringCharacters(v) + "\"", " ") + "]";
      BnfAttr newAttr = BnfElementFactory.createAttributeFromText(project, text);
      if (existing != null) {
        existing.replace(newAttr);
        return;
      }
      if (attrs == null) {
        PsiElement added = bnfFile.addAfter(newAttr.getParent(), null);
        bnfFile.addAfter(BnfElementFactory.createLeafFromText(project, "\n"), added);
        return;
      }
      List<BnfAttr> attrList = attrs.getAttrList();
      PsiElement anchor = attrList.isEmpty() ? attrs.getFirstChild() : attrList.get(attrList.size() - 1);
      attrs.addAfter(newAttr, anchor);
      attrs.addAfter(BnfElementFactory.createLeafFromText(project, "\n  "), anchor);
    }
  }
}
