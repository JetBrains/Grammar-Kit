# Grammar-Kit Changelog

## [Unreleased]

* Generator: per-artifact output paths `parserOutputPath`, `psiOutputDir`, `elementTypeHolderOutputPath`, `syntaxElementTypeHolderOutputPath` and `elementTypeConverterFactoryOutputPath`, relative to the grammar file's folder and used by the IDE and the CLI. An unset path falls back along `psiOutputDir` → `parserOutputPath`; the syntax element-type holder stays with the parser, the `IElementType` holder and the converter factory go with the PSI. A grammar without them generates where it did before
* Generator: `psiOutputPath` is deprecated in favor of `psiOutputDir`. It keeps its meaning (relative to the content root, Kotlin mode in the IDE only, ignored in Java mode and by the CLI); `psiOutputDir` wins when both are set, and the IDE and generation warn about `psiOutputPath`
* Generator CLI: new form `Main <grammar-file> [--parser-output <dir>] [--psi-output <dir>] ... [--strict-paths]` with one flag per path attribute; a flag overrides the grammar value with a warning, or fails under `--strict-paths`. The new form needs `--parser-output` or `parserOutputPath`. `--input-path` and `--psi-input` are repeatable. The legacy form `Main <output-dir> <grammars>` is deprecated; its `<output-dir>` still receives every artifact and wins over the output attributes of the grammar, with a warning
* IDE: `inputPath` and `psiInputPath` bound where the IDE looks up the project classes a grammar names (`psiInputPath`: `mixin`, `extends`, `stubClass`, `implements`, `psiImplUtilClass`). Each takes one folder or a list of folders (`psiInputPath=["../psi-src" "../util-src"]`), and the lookup covers their union; library classes, such as those of the IntelliJ SDK, are always found. **Migration:** the lookup of project classes is no longer project-wide; when unset it is the grammar file's folder. A grammar whose classes live elsewhere, e.g. in `<module>/grammars` with classes in `<module>/src`, needs `inputPath` (for example `inputPath=".."`); the new *Class outside the input path* inspection reports such classes with a quick fix that adds their source root to the list, and generation prints a warning
* IDE: inlay hints with the resolved folder of each path attribute, and quick documentation for the new attributes
* Parser runtime: render token-set `consumeToken`/`consumeTokenSmart(TokenSet)` expected and completion variants by token name instead of a raw `IElementType[]` toString
* **Compatibility: the minimum supported IDE is now 2025.2 (build 252).** Use Grammar-Kit 2023.3.4 for 2023.3–2025.1.
* Parser runtime: do not extend a collapsed marker during error recovery. `getLatestExtensibleDoneMarker` now skips collapsed markers, so successive tokens are no longer merged into a non-composite marker. This aligns Live Preview with the IntelliJ Platform copy of `GeneratedParserUtilBase`, which has behaved this way since 2023.1; the check needs an API only available from 252, which is what sets the new floor.
* Parser runtime: `DUMMY_BLOCK` now reuses the platform's `com.intellij.psi.DummyBlockType` instead of a private copy, and marker access goes through the `PsiBuilder.Marker` interface instead of downcasting to `PsiBuilderImpl`. `GeneratedParserUtilBase.DummyBlock` is deprecated for removal.
* Parser runtime: `MAX_CHILDREN_IN_TREE`, the `DUMMY_BLOCK` chunk size, is now public, so tree-walking code no longer hardcodes it.
* BNF completion: keyword and attribute completion now test dummy blocks against the platform's `DummyBlockType.DummyBlock`.
* BNF completion: `getDummyAwarePrevSibling` now unwraps a `DUMMY_BLOCK` reached by climbing to a parent boundary, not just one found as a direct sibling, so keyword completion in grammars of twenty or more top-level items resumes after the last rule instead of re-parsing from the start of the file.
* Generator: drop the unused annotation import that generated PSI impls picked up from an annotated superclass constructor.
* Generator: generated sources are written with `\n` on every platform, and a CRLF grammar or `classHeader` file no longer inserts a blank line after every `// rule expression` comment [#468](https://github.com/JetBrains/Grammar-Kit/issues/468)
* Generator: grammar and `classHeader` files are decoded by their byte order mark, else as UTF-8, and generated files are encoded to match. Standalone (CLI/Gradle) runs previously followed the JVM default charset, so a non-ASCII grammar produced different bytes on different hosts and a UTF-16 grammar could not be read at all
* Generator: case conversion and number formatting are locale-independent, so generated code no longer varies with the default locale (Turkish `i`/`I`, non-Latin digit systems). Also fixes JFlex keyword completion and the Live Preview token lookup
* Generator CLI: accept forward-slash, root-relative and drive-relative grammar paths - `Main` split the argument on `File.separator` only, so on Windows `out/dir C:/proj/grammars/My.bnf` silently found no grammars. Wildcard matches are also processed in a stable, name-sorted order

## [2023.3.4]

* Maven Central: publish `org.jetbrains:grammar-kit` as a single self-contained jar again. After the multi-module split in 2023.3.3 the published POM declared transitive dependencies on subprojects, breaking the artifact.

## [2023.3.3]

* JFlex: update library from jflex-1.9.2 to jflex-1.10.17
* Generator: fix parser generation for reserved-name rules passed as meta/external arguments
* Find Usages: search `.bnf` files for private Java/Kotlin declarations; Kotlin support gated behind an optional Kotlin plugin dependency [#448](https://github.com/JetBrains/Grammar-Kit/pull/448)

## [2023.3.2]

* Generator: Kotlin parser generation via IntelliJ Platform `syntax-api` (https://github.com/JetBrains/Grammar-Kit/pull/417)
* Fix incorrect import with multiple TYPE_USE annotations [#438](https://github.com/JetBrains/Grammar-Kit/pull/438)
* Fix duplicate @NotNull annotation for qualified return types [#439](https://github.com/JetBrains/Grammar-Kit/pull/439)

## [2023.3.1]

* BNF Highlighting: distinguish explicit vs. implicit tokens [#383](https://github.com/JetBrains/Grammar-Kit/pull/383) by @fan-tom
* Generator: allow configuring fallback stub element type [#403](https://github.com/JetBrains/Grammar-Kit/pull/403)
* Generator: fix invalid @Experimental annotation generation for 2025.1 [#399](https://github.com/JetBrains/Grammar-Kit/pull/400)
* BNF: fix potential NPE in attribute compatibility resolution [#404](https://github.com/JetBrains/Grammar-Kit/issues/404)
* Generator: remove Fleet-related generation
* Context menu: Remove actions: "Fleet: Generate Parser Code", "Fleet: Generate JFlex Lexer", "Fleet: Run JFlex Generator"

## [2023.3]

* JFlex: update library from jflex-1.9.1 to jflex-1.9.2 #349
* Update IntelliJ Platform to `2023.3`
* Compatibility: IntelliJ IDEA 2024.2
* BNF Highlighting: highlight pinned elements re-using _Language Defaults | Identifiers | Reassigned local variable_ instead of custom setting
* Context menu: Fleet: Generate Parser Code
* Context menu: Fleet: Generate JFlex Lexer
* Context menu: Fleet: Run JFlex Generator

## [2022.3.2]

* JFlex: complete classes in java references
* JFlex: support generic java class names #333
* JFlex: extract skeleton from jflex jar #332
* JFlex: update library from 1.7.0-2 to jflex-1.9.1 #325
* JFlex: support both Velocity 1.7 and 2.3 (IJ 232+) #331

## [2022.3.1]

* Update IntelliJ Platform to `2022.3.1`
* Fixed Exception with `2023.1 EAP`: "Do not use constructor injection" #323
* Fixed IAE: `FileEditorManagerImpl.$$$reportNull$$$0` (EA-746745)
* Fixed PIEAE: `CompositePsiElement.getContainingFile` (EA-746675)

## [2022.3]

* IJ SDK: update to 2022.3
* CI: Integration with [gradle-changelog-plugin](https://github.com/JetBrains/gradle-changelog-plugin)
* CI: GitHub Actions Workflow based on [IntelliJ Platform Plugin Template](https://github.com/JetBrains/intellij-platform-plugin-template)
* CI: Dependabot integration
* CI: Publishing to MavenCentral setup

## [2021.1.2]

* Generator: cache NEXT to avoid freezes
* Generator: avoid java-api in standalone mode #278
* Generator: fix NPE for "exact-types" + factory method #286
* Generator: fix missing @Override on visitor methods
* Generator: type annotations support (ASM)

## [2021.1]

* JFlex: update downloadable lib url #264
* Plugin: move java-related extensions to optional config #261
* Editor: do not resolve meta rule parameters to rules
* LivePreview: problem with meta rules #254

## [2020.3.1]

* Generator: add missing space after comma in types
* Generator: fix double annotations for compiled elements (#251)
* Generator: add override check if mixin present
* Generator: detailed warning on incorrect method spec (#252)

## [2020.3]

* Generator: add type annotations (in IDE only)
* Generator: add @override to visitor methods
* Generator: do not force child expr consume-type in a non-expr context
* Generator: skip "upper" rules in containing rules PSI (#248)
* Generator: switch default java version to 11
* Generator: use same charset as bnf explicitly
* Generator: introduce `generate=[fqn="yes/no"]` option
* Editor: highlight missing external methods (#242)
* Editor: more class references in strings
* Editor: in-place meta arg rename
* Editor: fix "redundant character escape" warning (#243)
* Compatibility: IntelliJ IDEA 2020.3

## [2020.1]

* Generator: fix an endless cycle on cyclic inheritance (#234)
* Generator: skip sections for string-matched tokens (#231)
* GPUB: fix pinned upper rules error reporting
* Compatibility: IntelliJ IDEA 2020.1

## [2019.3]

* Compatibility: IntelliJ IDEA 2019.3 EAP

## [2019.1.1]

* Generator: overridable parse_root_ and static parse_root_ methods
* Generator: support package prefixes
* JFlex: move generator output to Messages tool window
* JFlex: suppress all inspections in injected fragments

## [2019.1]

* Generator: "extraRoot" attribute to explicitly mark a rule as such
* Generator: method mixins with throws list
* Generator: method mixins with generic parameters
* RGH: cardinality calculation fix for meta rules usages
* Plugin: switch to year-based versions from least "compatible IDE" versions

## [2017.1.7]

* GPUB: extract extend_marker_impl and improve error elements handling
* Generator: fix base class calculation for merged AST and PSI
* NPE: JFlexStateUsageSearcher.processQuery

## [2017.1.6]

* Generator: generate Java 8 syntax: `generate=[java="8"]`
* Generator: generate TokenSets for token choices: `generate=[token-sets="yes"]`
* Generator: wrap anonymous classes with functions
* RGH: fix left rule with several usage detected as recursive

## [2017.1.5]

* Editor: _Move Element Left/Right_ action in BNF
* Editor: convert `expr?` to `[expr]` and back intention (#183)
* Generator: FIRST check with the exact `consumeTokenType` (#185)
* Generator/PSI: parameter annotations
* GPUB: configurable token-advancer

## [2017.1.4]

* Editor: inject Regexp in BNF and Java in JFlex
* Generator: less markers & less lines in generated code
* Generator: improve target dir detection, refresh files faster
* Generator: FIRST check external rules with non-external predicates
* GPUB: cleanup and error reporting tweaks
* GPUB: re-check recoverWhile condition after advance when recovering

## [2017.1.3]

* Generator: fix nested metas generation once again
* Editor: fix rule attrs being shown in File Structure (improves performance too)
* Editor: support custom folding regions (region/endregion comments)
* Editor: tweak pairing paren insertion
* Editor: fix incorrectly highlighted pin in expression-parsing rules
* Refactorings: move common sub-menu, reuse common shortcuts

## [2017.1.2]

* Editor: fix some recoverWhile highlighting
* Generator: drop confusing LexerAdapter generation
* Generator: allow predicate rules be public, left and recoverable
* Generator: make nested meta rules transparent for pinning
* JFlex: explicitly reuse *.flex encoding on generation

## [2017.1.1]

* Generator: per-rule psiPackage and psiImplPackage attributes
* Inspections: comment-based inspection suppression, e.g. `//noinspection BnfUnusedRule`
* Editor: improved java references highlighting and "Create Class" quick fixes
* JFlex: new download link and VM options to override defaults: `-Dgrammar.kit.jflex.jar=...`, `-Dgrammar.kit.jflex.skeleton=...`

## [2017.1]

* Plugin: switch to IntelliJ IDEA versioning scheme
* BNF and JFlex PSI: merge AST and PSI trees (memory/performance)
* Generator: support dash-separated and angle-quoted rules
* Generator: "psi-factory" support for merged AST and PSI trees
* Generator: honor explicitly set rule name
* Generator: fix freeze on generation several grammars at once

## [1.5.2]

* Generator: disable first-check in presence of external predicates
* Generator: support merged AST and PSI trees (psi.impl.source.tree.CompositePsiElement inheritors)
* Generator: add `generate=[psi-classes-map="yes"]` option
* Generator: alert of missing psi implementation methods #155
* Generator: merge multiple list-valued attributes, e.g. "implements", "methods"

## [1.5.1]

* RGH: rule-graph analysis fix for trivial rules (#153)
* Diagrams: NPE fix on app save/load
* Generator: support rule names that happen to be java reserved words (#32)

## [1.5.0]

* Generator: grammar analysis and expression parsing fixes
* Generator: include quoted tokens in token sequences

## [1.4.3]

* Generator: constructor and visitor fixes (issues 133, 135, 136)
* Copyright plugin integration
* IntelliJ compatibility: 2016.3, 2017.X

## [1.4.2]

* JFlex: more color options & better AST
* Generator: meta rule parameter as 'recoverWhile' predicate
* Generator: support 'extends' with 'upper' and 'external' modifiers
* Generator/PSI: fix for fake rules PSI accessors calculation
* Generator/PSi: improved methods/classes names generation logic

## [1.4.0]

* Generator: introduce "hooks" attribute and white-space binders #91
* Generator: override 'gen' folder name via 'grammar.kit.gen.dir' system property
* Generator: generate elementTypes for fake rules when needed #76
* Generator: improved/unified identifiers generation #97
* Generator/PSI: generate constructors from super-class #105
* JFlex: 1.6 syntax and running
* JFlex: file structure popup (Ctrl-F12)
* JFlex: additional arguments via 'grammar.kit.gen.jflex.args' system property
* JFlex: resolve returned token constants & yybegin(state) in action code
* JFlex: unify default generation path with BNF generator #96
* Editor: improved completion for angles-quoted rules

## [1.3.0]

* LivePreview: critical bugs fixed, revitalized
* Generator: "upper" rules initial (no proper analyzer support)
* Generator/GPUB: introduce frame.resultType for manual manipulation
* Generator/Visitor: "visitor-value" generate option to generate `Visitor<R>`
* Generator: more "generate" options: elements, element-case, token-case

## [1.2.1]

* Generator/PSI: fix generic and vararg types generation
* Generator/PSI: fix private recursive rules handling
* Generator: made a parser extend com.intellij.lang.LightPsiParser
* Known exceptions fixed, rebuilt with IntelliJ Platform 14.1.4
* Editor: method reference navigation revived

## [1.2.0]

* Generator: mixin-class methods can be used as method-mixin's to populate rule PSI interface
* Generator: output directories detection for JFlex/BNF generators
* Generator: "generate" attribute supersedes global "generateXXX" attributes
* Generator: compact local variables names by default to improve code readability
* Generator: better PSI generation in complex "extends" / "elementType" cases
* Generator: improved rule content calculation leading to more correct PSI classes
* Generator/Pratt: no more explicit PsiBuilder.Marker manipulations in generated code
* LivePreview: pre-configured tokens are dropped, numbers/strings/whitespaces detected
* BNF: allow "-" in rule names and other identifiers

## [1.1.10]

* GPUB: improve error reporting in some cases
* Generator/Editor: performance fix
* JFlex: treat "%eof{ return;" case as forced comment instead of error

## [1.1.8] / 1.1.9

* Refactoring: expression chooser for introduce rule
* JFlex: local jar/skeleton detection
* Generator: parser-based keyword completion improvements
* Generator: expression parsing improvements

## [1.1.6] / 1.1.7

* PSI generator: Improve *methods* attribute semantics: rename/add new PSI tree accessors
* PSI generator: Drop obsolete *methodRenames* attribute and add *generateTokenAccessors*
* Live Preview: Auto-generate tokens from usage (no more BAD_TOKEN)
* Editor: Examples added to attributes documentation (Ctrl-Q)
* Editor: Turn grammar spell-check

## [1.1.5]

* Historical typo fixed: _recoverUntil_ attribute renamed to _recoverWhile_ (indeed it always meant _while_)
* Editor: recoverable rule highlighting, help improved for _pin_ and _recoverWhile_
* GPUB: cleanup and OOM protection
* Generator: parser size reduced, fragment parsing fixed, empty tokens support (lexer-based preprocessors)
* Generator: simple #auto recovery predicate generation, i.e. _recoverWhile_ = "#auto"

## [1.1.4]

* JFlex language support: highlighting/navigation/completion/rename
* Generator: parser size reduced (most of PsiBuilder-specific logic moved to GPUB)

## [1.1.3]

* Extensibility: "extends" hooks in GPUB
* Generator: compact token sequence parsing

## [1.1.2]

* Context menu: Generate JFlex \*.flex file
* Context menu: Run JFlex generator
* Context menu: Create custom parser util class

## [1.1.1]

* IDEA Platform 12.1 compatibility

## [1.1.0]

* [Live Preview](TUTORIAL.md) mode for fast language prototyping
* Live Preview: _Highlight Grammar_ action helps visually debug grammars
* _stubParserClass_ attribute renamed to _parserUtilClass_ for consistency
* StubIndex support via _stubClass_ attribute or direct _implements/mixin_ approach

## [1.0.9]

* [Pratt-like](http://javascript.crockford.com/tdop/tdop.html) expression parsing stabilized, see [grammar sample](testData/java/ExprParser.bnf) for more
* No compile errors in generated code on cold start
* Drop unneeded inheritance checks during parse-time

## [1.0.8]

* Experimental [Pratt-like](http://javascript.crockford.com/tdop/tdop.html) expression parsing ([compact grammars and improved performance](testData/java/ExprParser.bnf))
* Per-rule elementTypeClass/Factory attribute & empty elementType attribute support
* CamelCase rule names support and PSI classes calculation fixes
* Grammar code folding for attribute groups and multiline comments

## [1.0.7]

* Attribute pattern navigation & inspection
* Short error messages generation instead of long token lists
* Token sequence completion
* Standalone invocation (for ant integration & etc.)

## [1.0.6]

* Grammar diagram (UML support plugin required)
* Dedicated "tokens" attribute
* Minor fixes

## [1.0.5]

* PSI visitor generation
* * better children discovery (esp. for left rules)
  * user methods and method mixins
  * *fake* rules to generate better hierarchy

## [1.0.4]

* Bug fixes and performance

## [1.0.3]

* Improved PSI generation (*extends* and *elementType* attributes handling)
* Configurable FIRST-based parser optimization

## [1.0.2]

* Error recovery: extended *pinning*
* Pin marker annotator
* Configurable colors (Settings/Editor/Colors and Fonts/Grammar)
* Parser-based context-aware keyword completion (sample)
* Language injection in string literals (sample)
* Performance improvement & other fixes

## [1.0.1]

* Inspection: Left-recursion detection

## [1.0]

* Highlighting
* Completion
* Navigation
* Refactorings: inline rule, introduce rule
* Intentions: flip choice branches
* Readable PsiBuilder-based recursive descent parser and PSI hierarchy generation

[Unreleased]: https://github.com/JetBrains/Grammar-Kit/compare/2023.3.2...HEAD
[2023.3.2]: https://github.com/JetBrains/Grammar-Kit/compare/2023.3.1...2023.3.2
[2023.3.1]: https://github.com/JetBrains/Grammar-Kit/compare/2023.3...2023.3.1
[2022.3.2]: https://github.com/JetBrains/Grammar-Kit/compare/2022.3.1...2022.3.2
[2022.3.1]: https://github.com/JetBrains/Grammar-Kit/compare/2022.3...2022.3.1
[2021.1.2]: https://github.com/JetBrains/Grammar-Kit/compare/2021.1...2021.1.2
[2020.3.1]: https://github.com/JetBrains/Grammar-Kit/compare/2020.3...2020.3.1
[2019.1.1]: https://github.com/JetBrains/Grammar-Kit/compare/2019.1...2019.1.1
[2017.1.7]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.6...2017.1.7
[2017.1.6]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.5...2017.1.6
[2017.1.5]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.4...2017.1.5
[2017.1.4]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.3...2017.1.4
[2017.1.3]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.2...2017.1.3
[2017.1.2]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.1...2017.1.2
[2017.1.1]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1...2017.1.1
[1.5.2]: https://github.com/JetBrains/Grammar-Kit/compare/1.5.1...1.5.2
[1.5.1]: https://github.com/JetBrains/Grammar-Kit/compare/1.5.0...1.5.1
[1.5.0]: https://github.com/JetBrains/Grammar-Kit/compare/1.4.3...1.5.0
[1.4.3]: https://github.com/JetBrains/Grammar-Kit/compare/1.4.2...1.4.3
[1.4.2]: https://github.com/JetBrains/Grammar-Kit/compare/1.4.0...1.4.2
[1.4.0]: https://github.com/JetBrains/Grammar-Kit/compare/1.3.0...1.4.0
[1.3.0]: https://github.com/JetBrains/Grammar-Kit/compare/1.2.1...1.3.0
[1.2.1]: https://github.com/JetBrains/Grammar-Kit/compare/1.2.0...1.2.1
[1.2.0]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.10...1.2.0
[1.1.10]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.8...1.1.10
[1.1.8]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.6...1.1.8
[1.1.6]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.5...1.1.6
[1.1.5]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.4...1.1.5
[1.1.4]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.3...1.1.4
[1.1.3]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.2...1.1.3
[1.1.2]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.1...1.1.2
[1.1.1]: https://github.com/JetBrains/Grammar-Kit/compare/1.1.0...1.1.1
[1.1.0]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.9...1.1.0
[1.0.9]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.8...1.0.9
[1.0.8]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.7...1.0.8
[1.0.7]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.6...1.0.7
[1.0.6]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.5...1.0.6
[1.0.5]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.4...1.0.5
[1.0.4]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.3...1.0.4
[1.0.3]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.2...1.0.3
[1.0.2]: https://github.com/JetBrains/Grammar-Kit/compare/1.0.1...1.0.2
[1.0.1]: https://github.com/JetBrains/Grammar-Kit/compare/1.0...1.0.1
[2023.3]: https://github.com/JetBrains/Grammar-Kit/compare/2022.3.2...2023.3
[2022.3]: https://github.com/JetBrains/Grammar-Kit/compare/2021.1.2...2022.3
[2021.1]: https://github.com/JetBrains/Grammar-Kit/compare/2020.3.1...2021.1
[2020.3]: https://github.com/JetBrains/Grammar-Kit/compare/2020.1...2020.3
[2020.1]: https://github.com/JetBrains/Grammar-Kit/compare/2019.3...2020.1
[2019.3]: https://github.com/JetBrains/Grammar-Kit/compare/2019.1.1...2019.3
[2019.1]: https://github.com/JetBrains/Grammar-Kit/compare/2017.1.7...2019.1
[2017.1]: https://github.com/JetBrains/Grammar-Kit/compare/1.5.2...2017.1
[1.0]: https://github.com/JetBrains/Grammar-Kit/commits/1.0
