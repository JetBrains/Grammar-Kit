/*
 * Copyright 2011-2025 JetBrains s.r.o. Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE file.
 */

package org.intellij.grammar.generator;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.MessageType;
import com.intellij.openapi.util.Ref;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.CharsetToolkit;
import com.intellij.psi.PsiElement;
import com.intellij.util.ObjectUtils;
import com.intellij.util.containers.ContainerUtil;
import com.intellij.util.containers.JBIterable;
import com.intellij.util.containers.MultiMap;
import org.intellij.grammar.BnfPaths;
import org.intellij.grammar.BnfPathsResolution;
import org.intellij.grammar.KnownAttribute;
import org.intellij.grammar.analysis.BnfFirstNextAnalyzer;
import org.intellij.grammar.generator.NodeCalls.*;
import org.intellij.grammar.generator.java.JavaNames;
import org.intellij.grammar.java.JavaHelper;
import org.intellij.grammar.java.PsiHelperFactory;
import org.intellij.grammar.psi.*;
import org.intellij.grammar.psi.impl.GrammarUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

import static java.lang.String.format;
import static org.intellij.grammar.generator.ParserGeneratorUtil.ConsumeType;
import static org.intellij.grammar.generator.ParserGeneratorUtil.getRegexpTokenRegexp;
import static org.intellij.grammar.generator.ParserGeneratorUtil.getTokenType;
import static org.intellij.grammar.generator.ParserGeneratorUtil.isRegexpToken;
import static org.intellij.grammar.generator.ParserGeneratorUtil.matchesAny;
import static org.intellij.grammar.generator.RuleGraphHelper.hasElementType;
import static org.intellij.grammar.psi.BnfAst.*;
import static org.intellij.grammar.psi.BnfAttributes.getAttribute;
import static org.intellij.grammar.psi.BnfAttributes.getRootAttribute;
import static org.intellij.grammar.psi.BnfRules.getSynonymTargetOrSelf;

/**
 * Sealed base for the BNF-to-source code emitters. A {@code Generator} consumes a parsed
 * {@link BnfFile} together with its {@link GenOptions} and produces a parser (and, depending on
 * the target, PSI / element-type holders) by writing source files through {@link FilePrinter}
 * and {@link OutputOpener}.
 * <p>
 * This class owns target-agnostic concerns: locating rules, computing element types, building
 * the rule graph and FIRST/NEXT analysis, tracking lambdas/meta-method fields shared across
 * generated parser methods, and gathering token sets emitted for token-choice expressions.
 * Anything that depends on the target language's syntax (method generation, node calls, recovery
 * snippets) is left abstract for subclasses to implement.
 * <p>
 * Subclasses are sealed to {@link JavaParserGenerator} and {@link KotlinParserGenerator}.
 * Instances are single-use: state accumulated during one {@link #generate()} call is not reset.
 */
public sealed abstract class Generator permits JavaParserGenerator, KotlinParserGenerator {
  private static final Logger LOG = Logger.getInstance(Generator.class);

  /**
   * The input BNF file to generate the parser from.
   */
  protected final @NotNull BnfFile myFile;
  protected final @NotNull BnfPathsResolution myPaths;

  /**
   * The package prefix of each output folder, by the folder path: the leading part of a class
   * package that the folder does not repeat as subfolders (the package prefix of a source root).
   */
  protected final @NotNull Function<? super String, String> myPackagePrefixes;
  protected final @NotNull String mySourcePath;
  protected final @Nullable String myGrammarRoot;
  protected final @Nullable String myGrammarRootParser;

  protected final @NotNull GenOptions G;
  protected final @NotNull NameRenderer R;
  public final Names N;

  private final @NotNull String myOutputFileExtension;
  protected final @NotNull OutputOpener myOpener;
  protected NameShortener myShortener;
  private FilePrinter myPrinter;
  protected final RuleGraphHelper myGraphHelper;
  protected final BnfFirstNextAnalyzer myFirstNextAnalyzer;
  protected final ExpressionHelper myExpressionHelper;
  protected final JavaHelper myJavaHelper;
  private final @NotNull Map<KnownAttribute<?>, JavaHelper> myScopedHelpers = new HashMap<>();
  /** Whether a class named by an attribute is outside the input path, by "attribute class"; each class is reported once. */
  private final @NotNull Map<String, Boolean> myInputScopeChecks = new HashMap<>();

  final @NotNull Map<String, RuleInfo> myRuleInfos = new TreeMap<>();

  /**
   * Collection of token sets corresponding to each of the token choice
   * expressions in the grammar.
   */
  protected final Map<String, Collection<String>> myChoiceTokenSets = new TreeMap<>();

  /**
   * Contains information regarding all the tokens in the grammar.
   * The entries are divided into two categories:
   * 1. Token entries based on the `tokens` attribute in the grammar.
   * These entries are *reversed* and map the token text to the token name.
   * 2.
   */
  protected final Map<String, String> mySimpleTokens;

  /**
   * Names of the tokens the grammar consumes, collected as consume calls are emitted.
   */
  protected final @NotNull Set<String> myTokensUsedInGrammar = new LinkedHashSet<>();

  /**
   * Maps field names to their corresponding parser function bodies.
   * These functions are generated as lambda fields in the parser implementation.
   */
  protected final @NotNull Map<String, String> myParserLambdas = new HashMap<>();
  /**
   * Maps field names to their corresponding parser class fully qualified names (FQNs).
   */
  protected final @NotNull Map<String, String> myRenderedLambdas = new HashMap<>();
  protected final @NotNull Set<String> myInlinedChildNodes = new HashSet<>();
  /**
   * Some meta-method calls use only static parsers as arguments,
   * i.e. they don't reference meta-method parameters,
   * we want to cache them in static fields.
   * <p/>
   * Mapping: <code> meta field name -> meta method call </code>
   */
  protected final Map<String, String> myMetaMethodFields = new HashMap<>();


  protected Generator(@NotNull BnfFile psiFile,
                      @NotNull String sourcePath,
                      @NotNull Function<? super String, String> packagePrefixes,
                      @NotNull String outputFileExtension,
                      @NotNull OutputOpener outputOpener,
                      @NotNull NameRenderer nameRenderer,
                      @NotNull BnfPathsResolution paths) {
    myFile = psiFile;

    G = new GenOptions(psiFile);
    N = G.names;
    R = nameRenderer;
    mySourcePath = sourcePath;
    myPaths = paths;
    myPackagePrefixes = packagePrefixes;
    myOutputFileExtension = outputFileExtension;
    myOpener = outputOpener;

    BnfRule rootRule = ContainerUtil.getFirstItem(psiFile.getRules());
    myGrammarRoot = rootRule == null ? null : rootRule.getName();
    myGrammarRootParser = rootRule == null ? null : getRootAttribute(rootRule, KnownAttribute.PARSER_CLASS);
    mySimpleTokens = new LinkedHashMap<>(getTokenTextToNameMap(myFile));
    myGraphHelper = RuleGraphHelper.getCached(psiFile);
    myFirstNextAnalyzer = BnfFirstNextAnalyzer.createAnalyzer(true);
    myExpressionHelper = new ExpressionHelper(myFile, myGraphHelper, this::addWarning);
    myJavaHelper = JavaHelper.getJavaHelper(myFile);
  }

  /**
   * Runs the full generation pipeline for this target: emits the parser and any auxiliary
   * artifacts (element-type holders, PSI interfaces/impls, visitor) the target supports.
   */
  public abstract void generate() throws IOException;

  /**
   * Emits only the parser source(s). One file is produced per distinct
   * {@link KnownAttribute#PARSER_CLASS} value across the grammar's rules.
   */
  public abstract void generateParser() throws IOException;

  /** Emits the {@link KnownAttribute#CLASS_HEADER classHeader} preamble for {@code className}, if one is configured. */
  protected final void generateFileHeader(String className) {
    String header = getRootAttribute(myFile, KnownAttribute.CLASS_HEADER, className);
    String text = StringUtil.isEmpty(header) ? "" : getStringOrFile(header);
    if (StringUtil.isNotEmpty(text)) {
      out(text);
    }
    resetOffset();
  }

  /**
   * If the classHeader is a file path, loads the file content and returns it.
   * If it's a string representing a comment, returns it as is.
   * Otherwise, wraps the string in a comment.
   */
  private String getStringOrFile(String classHeader) {
    try {
      File file = new File(mySourcePath, classHeader);
      // bytesToString: a BOM if the file has one, otherwise the grammar's own charset - the same
      // one the output is written with, UTF-8 standalone and the project encoding in the IDE.
      // convertLineSeparators because out() splits on '\n' only, so a CRLF header file would
      // otherwise leave a stray '\r' at the end of every header line of every generated file.
      if (file.exists()) {
        byte[] bytes = FileUtil.loadFileBytes(file);
        return StringUtil.convertLineSeparators(CharsetToolkit.bytesToString(bytes, myFile.getVirtualFile().getCharset()));
      }
    }
    catch (IOException ex) {
      LOG.error(ex);
    }
    return classHeader.startsWith("//") || classHeader.startsWith("/*")
           ? classHeader
           : StringUtil.countNewLines(classHeader) > 0
             ? "/*\n" + classHeader + "\n*/"
             :
             "// " + classHeader;
  }

  /**
   * Opens an output file for {@code className} under {@code basePath} (with the package prefix of
   * {@code basePath} in {@link #myPackagePrefixes} stripped from the FQN), and installs a fresh {@link FilePrinter} as the current output sink.
   * Callers pass the resolved path attribute that owns the artifact, e.g.
   * {@code myPaths.pathString(KnownAttribute.PARSER_OUTPUT_PATH)} —
   * {@link BnfPathsResolution#pathString} throws if the attribute has no value, so a missing
   * directory surfaces at the call site rather than here.
   */
  protected void openOutput(@NotNull String className, @NotNull String basePath) throws IOException {
    String packagePrefix = myPackagePrefixes.apply(basePath);
    String classNameAdjusted = packagePrefix.isEmpty() ? className : StringUtil.trimStart(className, packagePrefix + ".");
    File file = new File(basePath, classNameAdjusted.replace('.', File.separatorChar) + "." + myOutputFileExtension);
    myPrinter = new FilePrinter(myOpener.openOutput(className, file, myFile));
  }

  protected void closeOutput() {
    myPrinter.close();
  }

  /**
   * Returns a {@link JavaHelper} whose class-lookup scope is narrowed by the {@code *InputPath}
   * sibling of {@code attribute}, anchored at the BNF psi node that declares it. When the
   * attribute is not declared in the grammar, falls back to the rule (or file) — in which case
   * only the global {@code inputPath} default applies.
   */
  protected final @NotNull JavaHelper helperFor(@Nullable BnfRule rule, @NotNull KnownAttribute<?> attribute) {
    // BnfPaths.referencePaths consults grammar-level (root) attributes; per-rule scoping is not
    // supported today. The rule parameter is retained for callers' clarity and future expansion.
    PsiHelperFactory factory = myFile.getProject().getService(PsiHelperFactory.class);
    if (factory == null) {
      // Headless / CLI: AsmHelper has no scope concept; one shared instance is sufficient.
      return myJavaHelper;
    }
    return myScopedHelpers.computeIfAbsent(attribute, attr -> factory.getInstance(myPaths, attr));
  }

  /**
   * Warns once per class when {@code className}, named by {@code attribute} (mixin, extends,
   * stubClass, implements, psiImplUtilClass), is a project class outside the {@code *InputPath} scope of the attribute:
   * the generator then cannot see its methods and silently emits different PSI. The warning goes
   * through {@link #addWarning}, never into the generated code. Headless runs have no project
   * index and no scope, so they skip the check.
   *
   * @return whether the class is outside the input path, reported now or before
   */
  protected final boolean checkInputScope(@Nullable String className, @NotNull KnownAttribute<?> attribute) {
    // a name without a dot is a rule (extends=rule) or a class of the default package
    if (StringUtil.isEmpty(className) || !className.contains(".")) return false;
    String rawClassName = JavaNames.getRawClassName(className);
    return myInputScopeChecks.computeIfAbsent(attribute.getName() + " " + rawClassName,
                                              key -> reportClassOutsideInputScope(rawClassName, attribute));
  }

  private boolean reportClassOutsideInputScope(@NotNull String className, @NotNull KnownAttribute<?> attribute) {
    PsiHelperFactory factory = myFile.getProject().getService(PsiHelperFactory.class);
    if (factory == null) return false;
    var root = factory.findClassRootOutsideScope(myPaths, attribute, className);
    if (root == null) return false;
    KnownAttribute<?> inputAttribute = ObjectUtils.notNull(BnfPaths.INPUT_FOR.get(attribute), KnownAttribute.INPUT_PATH);
    addWarning(myFile.getName() + ": " + attribute.getName() + " class " + className + " is outside the input path " +
               StringUtil.join(BnfPaths.referencePaths(myPaths, attribute), ", ") + " but found in " + root.getPath() +
               "; its methods are not used for generation. Add the folder that holds it to " + inputAttribute.getName() +
               " (or inputPath)");
    return true;
  }

  public void out(String s, Object... args) {
    myPrinter.out(s, args);
  }

  public void out(String s) {
    myPrinter.out(s);
  }

  public void newLine() {
    out("");
  }

  public @NotNull String shorten(@NotNull String s) {
    return myShortener.shorten(s);
  }

  /** Sets indent in the printer to zero. */
  protected void resetOffset() {
    myPrinter.resetOffset();
  }

  protected enum TypeKind {CLASS, INTERFACE, ABSTRACT_CLASS}

  /**
   * Returns the short names of generated PSI interface/impl classes that are reachable from
   * {@code packageName} via {@code imports} (own package or wildcard imports). The result feeds
   * the name shortener so that those generated classes are not accidentally short-named to clash.
   */
  protected @NotNull Set<String> collectClasses(@NotNull Set<String> imports, @NotNull String packageName) {
    Set<String> includedPackages = JBIterable.from(imports)
      .filter(o -> !o.startsWith("static") && o.endsWith(".*"))
      .map(o -> StringUtil.trimEnd(o, ".*"))
      .append(packageName).toSet();
    Set<String> includedClasses = new HashSet<>();
    for (RuleInfo info : myRuleInfos.values()) {
      if (includedPackages.contains(info.intfPackage)) includedClasses.add(StringUtil.getShortName(info.intfClass));
      if (includedPackages.contains(info.implPackage)) includedClasses.add(StringUtil.getShortName(info.implClass));
    }
    return includedClasses;
  }

  /**
   * Returns the constant name a {@code Parser} lambda for {@code nodeCall} should be referenced
   * by, registering its body in {@link #myParserLambdas} on first request. If the call doesn't
   * just delegate to {@code nextName(...)}, that {@code nextName} is added to
   * {@link #myInlinedChildNodes} so its child generation is skipped (the lambda inlines it).
   */
  @NotNull String getParserLambdaRef(@NotNull NodeCall nodeCall, @NotNull String nextName) {
    String constantName = CommonRendererUtils.getWrapperParserConstantName(nextName);
    String targetClass = myRenderedLambdas.get(constantName);
    if (targetClass != null) {
      return StringUtil.getShortName(targetClass) + "." + constantName;
    }
    else if (!myParserLambdas.containsKey(constantName)) {
      String call = nodeCall.render(R);
      myParserLambdas.put(constantName, call);
      if (!call.startsWith(nextName + "(")) {
        myInlinedChildNodes.add(nextName);
      }
    }
    return constantName;
  }

  @NotNull RuleInfo ruleInfo(@NotNull BnfRule rule) {
    return Objects.requireNonNull(myRuleInfos.get(rule.getName()));
  }

  /**
   * Marks rules whose generated PSI impl should be {@code abstract}: rules without modifiers,
   * recovery, or hooks, that aren't reused as another rule's element type, aren't the grammar
   * root, and the rule graph reports as collapsible with no incoming references.
   */
  protected void calcAbstractRules() {
    final var reusedRules = new HashSet<String>();
    for (BnfRule rule : myFile.getRules()) {
      String elementType = getAttribute(rule, KnownAttribute.ELEMENT_TYPE);
      BnfRule r = elementType != null ? myFile.getRule(elementType) : null;
      if (r != null && r != rule) reusedRules.add(r.getName());
    }
    for (BnfRule rule : myFile.getRules()) {
      if (reusedRules.contains(rule.getName())) continue;
      if (myGrammarRoot.equals(rule.getName())) continue;
      if (!rule.getModifierList().isEmpty()) continue;
      if (getAttribute(rule, KnownAttribute.RECOVER_WHILE) != null) continue;
      if (!getAttribute(rule, KnownAttribute.HOOKS).isEmpty()) continue;

      if (myGraphHelper.canCollapse(rule) && myGraphHelper.getFor(rule).isEmpty()) {
        ruleInfo(rule).isAbstract = true;
      }
    }
  }

  /**
   * Generates a method corresponding to a given rule.
   */
  abstract void generateNode(BnfRule rule, BnfExpression initialNode, String funcName, Set<BnfExpression> visited);

  @NotNull NodeCall generateNodeCall(@NotNull BnfRule rule, @Nullable BnfExpression node, @NotNull String nextName) {
    return generateNodeCall(rule, node, nextName, null);
  }

  /**
   * Builds the {@link NodeCall} that invokes the parser for {@code node} from inside {@code rule}.
   * For tokens this is a {@code consumeToken}; for sub-rules, a method call to the generated rule
   * function; for external/meta references, the appropriate external/meta call. {@code nextName}
   * is the function name to use when the call has to be inlined as a nested helper.
   */
  abstract NodeCall generateNodeCall(@NotNull BnfRule rule,
                                     @Nullable BnfExpression node,
                                     @NotNull String nextName,
                                     @Nullable ConsumeType forcedConsumeType);

  /**
   * If {@code children} is a homogeneous list of at least two tokens, registers a token-set
   * constant for them in {@link #myChoiceTokenSets} and returns a {@code consumeTokenFast(set)}
   * call. Returns {@code null} when no such optimization applies.
   */
  @Nullable NodeCall generateTokenChoiceCall(@NotNull List<BnfExpression> children,
                                             @NotNull ConsumeType consumeType,
                                             @NotNull String funcName) {
    Collection<String> tokenNames = getTokenNames(myFile, children, 2);
    if (tokenNames == null) return null;

    Set<String> tokens = new TreeSet<>();
    for (String tokenName : tokenNames) {
      if (!mySimpleTokens.containsKey(tokenName) && !mySimpleTokens.containsValue(tokenName)) {
        mySimpleTokens.put(tokenName, null);
      }
      tokens.add(getElementType(tokenName));
    }

    String tokenSetName = CommonRendererUtils.getTokenSetConstantName(funcName);
    myChoiceTokenSets.put(tokenSetName, tokens);
    return instantiateTokenChoiceCall(consumeType, tokenSetName);
  }

  /**
   * Folds a run of consecutive token children starting at {@code startIndex} into a single
   * {@code consumeTokens}/{@code parseTokens} call when at least two tokens fit. {@code skip}
   * is set to the number of children to bypass in the caller's loop, and pin information is
   * propagated through {@code pinMatcher}.
   */
  abstract @NotNull NodeCall generateTokenSequenceCall(@NotNull List<BnfExpression> children,
                                                       int startIndex,
                                                       PinMatcher pinMatcher,
                                                       boolean pinApplied,
                                                       Ref<Integer> skip,
                                                       @NotNull NodeCall nodeCall,
                                                       boolean rollbackOnFail,
                                                       ConsumeType consumeType);

  /** Builds the target-specific {@code consumeToken(set)} call that backs {@link #generateTokenChoiceCall}. */
  abstract @NotNull NodeCall instantiateTokenChoiceCall(@NotNull ConsumeType consumeType, @NotNull String tokenSetName);

  /**
   * Emits an early-exit FIRST-set check for {@code rule}: when the next token can't possibly
   * begin {@code rule}, return {@code false} immediately. Returns the (possibly cleared)
   * {@code frameName} to use in the section header when the FIRST set was emitted inline.
   */
  protected abstract @Nullable String generateFirstCheck(@NotNull BnfRule rule, @Nullable String frameName, boolean skipIfOne);

  /**
   * Maps an entry of a FIRST set (token name, quoted text, or rule reference marker) to the
   * generated element-type constant. Returns {@code null} for non-token entries (rules,
   * external markers like {@code <<…>>}) that have no concrete element type.
   */
  protected @Nullable String firstToElementType(String first) {
    if (first.startsWith("#") || first.startsWith("-") || first.startsWith("<<")) return null;
    String value = GrammarUtil.unquote(first);
    //noinspection StringEquality
    if (first != value) {
      String attributeName = getTokenName(value);
      if (attributeName != null && !first.startsWith("\"")) {
        return getElementType(attributeName);
      }
      return null;
    }
    return getElementType(first);
  }

  protected @Nullable String getTokenName(String value) {
    return mySimpleTokens.get(value);
  }

  void generateNodeChildren(BnfRule rule, String funcName, List<BnfExpression> children, Set<BnfExpression> visited) {
    for (int i = 0, len = children.size(); i < len; i++) {
      generateNodeChild(rule, children.get(i), funcName, i, visited);
    }
  }

  /**
   * Recursively emits helper parser methods for {@code child} (and, for external expressions,
   * for each non-atomic argument). Atomic and pure-token-sequence children are skipped because
   * their calls are inlined; children already marked as inlined via {@link #myInlinedChildNodes}
   * are also skipped.
   */
  void generateNodeChild(@NotNull BnfRule rule,
                         @NotNull BnfExpression child,
                         @NotNull String funcName,
                         int index,
                         @NotNull Set<BnfExpression> visited) {
    if (child instanceof BnfExternalExpression externalExpression) {
      // generate parameters
      List<BnfExpression> expressions = externalExpression.getExpressionList();
      for (int j = 1, size = expressions.size(); j < size; j++) {
        BnfExpression expression = expressions.get(j);
        if (GrammarUtil.isAtomicExpression(expression)) continue;
        if (expression instanceof BnfExternalExpression) {
          generateNodeChild(rule, expression, R.getNextName(funcName, index), j - 1, visited);
        }
        else {
          String nextName = R.getNextName(R.getNextName(funcName, index), j - 1);
          if (shallGenerateNodeChild(nextName)) {
            newLine();
            generateNode(rule, expression, nextName, visited);
          }
        }
      }
    }
    else if (!GrammarUtil.isAtomicExpression(child) && !isTokenSequence(rule, child)) {
      String nextName = R.getNextName(funcName, index);
      if (shallGenerateNodeChild(nextName)) {
        newLine();
        generateNode(rule, child, nextName, visited);
      }
    }
    // else do not generate
  }

  /**
   * Emits a call to an external rule / meta rule. {@code expressions} holds the call form
   * {@code [methodName, arg1, arg2, ...]}; if it targets an external grammar rule, that rule's
   * own argument list is merged in. Each argument is rendered via {@link #generateWrappedNodeCall}.
   * Returns a {@link MetaMethodCall} when the target is a meta rule, otherwise a
   * {@link MethodCallWithArguments}.
   */
  @NotNull NodeCall generateExternalCall(@NotNull BnfRule rule,
                                         @NotNull List<BnfExpression> expressions,
                                         @NotNull String nextName,
                                         @NotNull String stateHolder) {
    List<BnfExpression> callParameters = expressions;
    List<String> metaParameterNames = Collections.emptyList();
    String method = !expressions.isEmpty() ? expressions.get(0).getText() : null;
    String targetClassName = null;
    BnfRule targetRule = method == null ? null : myFile.getRule(method);
    // handle external rule call: substitute and merge arguments from external expression and rule definition
    if (targetRule != null) {
      if (BnfRules.isExternal(targetRule)) {
        metaParameterNames = GrammarUtil.collectMetaParameters(targetRule, targetRule.getExpression());
        callParameters = GrammarUtil.getExternalRuleExpressions(targetRule);
        method = callParameters.get(0).getText();
        if (metaParameterNames.size() < expressions.size() - 1) {
          callParameters = ContainerUtil.concat(callParameters, expressions.subList(metaParameterNames.size() + 1, expressions.size()));
        }
      }
      else {
        // a regular grammar rule: use its rendered method name so reserved-name rules (e.g. `to`) resolve correctly
        method = R.getFuncName(targetRule);
        String parserClass = ruleInfo(targetRule).parserClass;
        if (useTargetClassName(rule, parserClass)) {
          targetClassName = StringUtil.getShortName(parserClass);
        }
      }
    }
    method = String.valueOf(method);
    List<NodeArgument> arguments = new ArrayList<>();
    if (callParameters.size() > 1) {
      for (int i = 1, len = callParameters.size(); i < len; i++) {
        BnfExpression nested = callParameters.get(i);
        String argument = nested.getText();
        String argNextName;
        int metaIdx;
        if (argument.startsWith("<<") && (metaIdx = metaParameterNames.indexOf(argument)) > -1) {
          nested = expressions.get(metaIdx + 1);
          argument = nested.getText();
          argNextName = R.getNextName(nextName, metaIdx);
        }
        else {
          argNextName = R.getNextName(nextName, i - 1);
        }
        if (nested instanceof BnfReferenceOrToken) {
          if (myFile.getRule(argument) != null) {
            arguments.add(generateWrappedNodeCall(rule, nested, argument));
          }
          else {
            String tokenType = getElementType(argument);
            arguments.add(generateWrappedNodeCall(rule, nested, tokenType));
          }
        }
        else if (nested instanceof BnfLiteralExpression) {
          String attributeName = getTokenName(GrammarUtil.unquote(argument));
          if (attributeName != null) {
            arguments.add(generateWrappedNodeCall(rule, nested, attributeName));
          }
          else {
            arguments.add(new TextArgument(StringUtil.unquoteString(argument, '\'')));
          }
        }
        else if (nested instanceof BnfExternalExpression expression) {
          List<BnfExpression> expressionList = expression.getExpressionList();
          if (expressionList.size() == 1 && BnfRules.isMeta(rule)) {
            arguments.add(new MetaParameterArgument(formatMetaParamName(expressionList.get(0).getText())));
          }
          else {
            arguments.add(generateWrappedNodeCall(rule, nested, argNextName));
          }
        }
        else {
          arguments.add(generateWrappedNodeCall(rule, nested, argNextName));
        }
      }
    }
    return BnfRules.isMeta(targetRule) ? new MetaMethodCall(targetClassName, method, stateHolder, N.level, arguments)
                                   : new MethodCallWithArguments(method, stateHolder, N.level, arguments);
  }

  protected boolean useTargetClassName(@NotNull BnfRule rule, String parserClass) {
    return !parserClass.equals(ruleInfo(rule).parserClass);
  }

  /** Formats a meta-rule parameter name (the {@code <<x>>} placeholder text) to its identifier in generated code. */
  @NotNull String formatMetaParamName(@NotNull String s) {
    String argName = s.trim();
    return N.metaParamPrefix + (N.metaParamPrefix.isEmpty() || "_".equals(N.metaParamPrefix) ? argName : StringUtil.capitalize(argName));
  }

  /** Collects meta-parameter placeholders ({@code <<x>>}) used in {@code expression} and returns their generated parameter names. */
  protected final @NotNull List<String> collectMetaParametersFormatted(@NotNull BnfRule rule, @Nullable BnfExpression expression) {
    if (expression == null) return Collections.emptyList();
    return ContainerUtil.map(GrammarUtil.collectMetaParameters(rule, expression),
                             it -> formatMetaParamName(it.substring(2, it.length() - 2)));
  }

  /**
   * Returns the consume type that should be used when calling {@code rule}. A consume-type
   * forced by an enclosing expression rule is honored only when {@code contextRule} is itself
   * an expression rule; otherwise the rule's own default is used.
   */
  protected final @NotNull ConsumeType getRuleConsumeType(@NotNull BnfRule rule, @Nullable BnfRule contextRule) {
    ConsumeType forcedConsumeType = ExpressionGeneratorHelper.fixForcedConsumeType(myExpressionHelper, rule, null, null);
    if (forcedConsumeType != null && contextRule != null && myExpressionHelper.getExpressionInfo(contextRule) == null) {
      // do not force child expr consume-type in a non-expr context
      forcedConsumeType = null;
    }
    return ObjectUtils.chooseNotNull(forcedConsumeType, ConsumeType.forRule(rule));
  }

  /**
   * Resolves the consume type to use when emitting a call for {@code node} inside {@code rule}.
   * A non-leading sequence child whose preceding alternatives can also start at the same token
   * is forced back to {@link ConsumeType#DEFAULT} to avoid swallowing tokens belonging to a
   * sibling alternative.
   */
  protected final @NotNull ConsumeType getEffectiveConsumeType(@NotNull BnfRule rule,
                                                               @Nullable BnfExpression node,
                                                               @Nullable ConsumeType forcedConsumeType) {
    if (forcedConsumeType == ConsumeType.DEFAULT) return ConsumeType.DEFAULT;
    PsiElement parent = node == null ? null : node.getParent();

    if (forcedConsumeType == null && parent instanceof BnfSequence &&
        ContainerUtil.getFirstItem(((BnfSequence)parent).getExpressionList()) != node) {
      Set<BnfExpression> expressions = BnfFirstNextAnalyzer.createAnalyzer(false, false, o -> o != parent)
        .calcFirst((BnfExpression)parent);
      if (expressions.size() != 1 || expressions.iterator().next() != node) {
        return ConsumeType.DEFAULT;
      }
    }
    ConsumeType fixed = ExpressionGeneratorHelper.fixForcedConsumeType(myExpressionHelper, rule, node, forcedConsumeType);
    return fixed != null ? fixed : ConsumeType.forRule(rule);
  }

  /** True if {@code tokenName} is a regexp token that matches whitespace, isn't referenced by the grammar, and isn't a generic identifier/number. */
  protected final boolean isIgnoredWhitespaceToken(@NotNull String tokenName, @NotNull String tokenText) {
    return isRegexpToken(tokenText) &&
           !myTokensUsedInGrammar.contains(tokenName) &&
           matchesAny(getRegexpTokenRegexp(tokenText), " ", "\n") &&
           !matchesAny(getRegexpTokenRegexp(tokenText), "a", "1", "_", ".");
  }

  /**
   * Wraps the call for {@code nested} as a {@link NodeArgument} suitable for passing to another
   * generated parser function. Plain method calls become method references, meta-method calls
   * that don't reference meta-parameters are cached in static fields, and everything else is
   * rendered as a parser-lambda reference via {@link #getParserLambdaRef}.
   */
  @NotNull
  NodeArgument generateWrappedNodeCall(@NotNull BnfRule rule, @Nullable BnfExpression nested, @NotNull String nextName) {
    NodeCall nodeCall = generateNodeCall(rule, nested, nextName);
    if (nodeCall instanceof MetaMethodCall metaCall) {
      MetaMethodCallArgument argument = new MetaMethodCallArgument(metaCall);
      if (metaCall.referencesMetaParameter()) {
        return argument;
      }
      else {
        return renderer -> getMetaMethodFieldRef(argument.render(renderer), nextName);
      }
    }
    else if (useMethodCall(nodeCall)) {
      return renderer -> format("%s::%s", ((MethodCall)nodeCall).className(), ((MethodCall)nodeCall).methodName());
    }
    else {
      return renderer -> getParserLambdaRef(nodeCall, nextName);
    }
  }

  /** Caches a parameter-free meta-method {@code call} as a static {@code Parser} field and returns its name. */
  private @NotNull String getMetaMethodFieldRef(@NotNull String call, @NotNull String nextName) {
    String fieldName = CommonRendererUtils.getWrapperParserConstantName(nextName);
    myMetaMethodFields.putIfAbsent(fieldName, call);
    return fieldName;
  }

  boolean useMethodCall(NodeCall nodeCall) {
    return nodeCall instanceof MethodCall;
  }

  private boolean shallGenerateNodeChild(String funcName) {
    return !myInlinedChildNodes.contains(funcName);
  }

  /**
   * Builds the {@code #auto} recovery predicate for {@code rule}: a check that the current
   * token is none of the FIRST-of-NEXT element types. Registers it as a parser lambda and
   * returns its constant name. Emits a warning and produces an empty token list when the NEXT
   * set contains references that don't reduce to concrete element types.
   *
   * @noinspection StringEquality
   */
  protected String generateAutoRecoverCall(BnfRule rule) {
    Set<BnfExpression> nextExprSet = myFirstNextAnalyzer.calcNext(rule).keySet();
    Set<String> nextSet = BnfFirstNextAnalyzer.asStrings(nextExprSet);
    List<String> tokenTypes = new ArrayList<>(nextSet.size());

    for (String s : nextSet) {
      if (myFile.getRule(s) != null) continue; // ignore left recursion
      if (s == BnfFirstNextAnalyzer.MATCHES_EOF || s == BnfFirstNextAnalyzer.MATCHES_NOTHING) continue;

      boolean unknown = s == BnfFirstNextAnalyzer.MATCHES_ANY;
      String t = unknown ? null : firstToElementType(s);
      if (t != null) {
        tokenTypes.add(t);
      }
      else {
        tokenTypes.clear();
        addWarning(rule.getName() + " #auto recovery generation failed: " + s);
        break;
      }
    }

    StringBuilder sb = generateAutoRecoveryCall(tokenTypes);

    String constantName = rule.getName() + "_auto_recover_";
    myParserLambdas.put(constantName, sb.toString());
    return constantName;
  }

  /** Renders the body of the auto-recovery lambda — a {@code !nextTokenIsFast(...)} expression in the target language. */
  abstract StringBuilder generateAutoRecoveryCall(List<String> tokenTypes);

  protected final @NotNull String getElementType(String token) {
    return getTokenType(myFile, token, G.generateTokenCase);
  }

  protected final @NotNull String getElementType(BnfRule rule) {
    return CommonRendererUtils.getElementType(rule, G.generateElementCase);
  }

  /**
   * From the rule {@code extends} graph, builds the {@code EXTENDS_SETS_} groups: the element-type
   * sets the runtime uses to answer "is X-as-element-type also a Y?" Skips fake/synonym rules
   * with no own element type and drops smaller sets fully contained in larger ones.
   */
  protected @NotNull List<Set<String>> buildExtendsSet(@NotNull MultiMap<BnfRule, BnfRule> map) {
    if (map.isEmpty()) return Collections.emptyList();
    List<Set<String>> result = new ArrayList<>();
    for (Map.Entry<BnfRule, Collection<BnfRule>> entry : map.entrySet()) {
      Set<String> set = null;
      for (BnfRule rule : entry.getValue()) {
        RuleInfo ruleInfo = this.ruleInfo(rule);
        if (!hasElementType(rule)) continue;
        String elementType = ruleInfo.isFake && !ruleInfo.isInElementType ||
                             getSynonymTargetOrSelf(rule) != rule ? null : ruleInfo.elementType;
        if (StringUtil.isEmpty(elementType)) continue;
        if (set == null) set = new TreeSet<>();
        set.add(elementType);
      }
      if (set != null && set.size() > 1) result.add(set);
    }
    result.sort(Comparator.comparingInt(Set::size));
    for (ListIterator<Set<String>> it = result.listIterator(); it.hasNext(); ) {
      Set<String> smaller = it.next();
      for (Set<String> bigger : result.subList(it.nextIndex(), result.size())) {
        if (bigger.containsAll(smaller)) {
          it.remove();
          break;
        }
      }
    }
    return result;
  }

  /** Reports a generator warning — to {@code stdout} under tests, otherwise as an IDE notification. */
  public void addWarning(String text) {
    if (ApplicationManager.getApplication().isUnitTestMode()) {
      //noinspection UseOfSystemOutOrSystemErr
      System.out.println(text);
    }
    else {
      NotificationGroupManager.getInstance()
        .getNotificationGroup("grammarkit.parser.generator.log")
        .createNotification(text, MessageType.WARNING).notify(myFile.getProject());
    }
  }
}
