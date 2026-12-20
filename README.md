
Grammar-Kit
===========
[![official project](http://jb.gg/badges/official.svg)](https://confluence.jetbrains.com/display/ALL/JetBrains+on+GitHub)
[![Build Status](https://teamcity.jetbrains.com/app/rest/builds/buildType:(id:IntellijIdeaPlugins_GrammarKit_Build)/statusIcon.svg?guest=1)](https://teamcity.jetbrains.com/viewType.html?buildTypeId=IntellijIdeaPlugins_GrammarKit_Build&guest=1)
[![GitHub license](https://img.shields.io/badge/license-Apache%20License%202.0-blue.svg?style=flat)](http://www.apache.org/licenses/LICENSE-2.0)
[![X Follow](https://img.shields.io/badge/follow-%40JBPlatform-1DA1F2?logo=x)][jb:x]
[![Slack](https://img.shields.io/badge/Slack-%23intellij--platform-blue?style=flat-square&logo=Slack)][jb:slack]

An [IntelliJ IDEA plugin](http://plugins.jetbrains.com/plugin/6606) for language plugin developers.

Adds BNF Grammars and JFlex file editing support, and a parser/PSI code generator.

Quick links: [Latest dev build](https://teamcity.jetbrains.com/guestAuth/app/rest/builds/buildType:IntellijIdeaPlugins_GrammarKit_Build,status:SUCCESS/artifacts/content/GrammarKit*.zip),
[Changelog](CHANGELOG.md), [Tutorial](TUTORIAL.md), [How-to](HOWTO.md)

> [!IMPORTANT]
>
> Since 2022.3, Grammar-Kit plugin requires Java 17.

Open-source plugins built with Grammar-Kit:

* [Clojure-Kit](https://github.com/gregsh/Clojure-Kit), 
  [intellij-rust](https://github.com/intellij-rust/intellij-rust),
  [intellij-erlang](https://github.com/ignatov/intellij-erlang),
  [intellij-elm](https://github.com/intellij-elm/intellij-elm)
* [intellij-elixir](https://github.com/KronicDeth/intellij-elixir),
  [Perl5-IDEA](https://github.com/Camelcade/Perl5-IDEA),
  [Dart](https://github.com/JetBrains/intellij-plugins/tree/master/Dart), 
  [intellij-haxe](https://github.com/HaxeFoundation/intellij-haxe),
  [Cypher](https://github.com/neueda/jetbrains-plugin-graph-database-support)

See also [Custom Language Support Tutorial](https://plugins.jetbrains.com/docs/intellij/custom-language-support-tutorial.html).

General usage instructions
--------------------------
1. Create grammar \*.bnf file, see [Grammar.bnf](bnf-language/grammars/Grammar.bnf) in the plugin code.
2. Tune the grammar using _Live Preview_ + Structure view (Ctrl-Alt-P / Cmd-Alt-P)
3. Generate parser/ElementTypes/PSI classes (Ctrl-Shift-G / Cmd-Shift-G)
4. Generate lexer \*.flex file and then run JFlex generator (both via context menu) 
5. Implement ParserDefinition and add the corresponding registrations to the plugin.xml
6. Mix-in resolve and other non-trivial functionality to PSI

For Kotlin Multiplatform parsers using the `syntax-api`, set `generate=[parser-api="syntax"]` in the grammar header.
The parser will be generated as a Kotlin `object`. PSI classes are still generated as Java.
See [How-to](HOWTO.md#25-kotlin-parser-generation-with-syntax-api) for details.

Using with Gradle
-----------------

Invoking the parser generator from the IDE as described above is the preferred way.
For build-time generation, use the [gradle-grammar-kit-plugin](https://github.com/JetBrains/gradle-grammar-kit-plugin), keeping the following limitations in mind:

* The `mixin` and `psiImplUtilClass` attributes are **not supported**. These attributes reference user-written classes that typically extend or implement the generated PSI interfaces, so compiling them requires the generator's output — while the generator, in turn, needs them to produce correctly-typed code. Resolving this cycle would require a two-pass build, which the Gradle plugin does not implement. The in-IDE generator avoids the problem because it relies on IntelliJ Java support which supports incomplete code.
* Generic signatures and annotations on generated methods may not be correct for the same reason: without access to the resolved types of referenced classes, the generator falls back to less precise signatures.

If your grammar relies on `mixin` or `psiImplUtilClass`, generate the parser and PSI from the IDE and commit the generated sources instead of running the generator from Gradle.


Plugin features
===============

![Editor support](images/editor.png)

* Refactoring: extract rule (Ctrl-Alt-M/Cmd-Alt-M)
* Refactoring: introduce token (Ctrl-Alt-C/Cmd-Alt-C)
* Editing: flip _choice_ branches intention (via Alt-Enter)
* Editing: Unwrap/remove expression (Ctrl-Shift-Del/Cmd-Shift-Del)
* Navigation: quick grammar and flex file structure popup (Ctrl-F12/Cmd-F12)
* Navigation: go to related file (parser and PSI) (Ctrl-Alt-Home/Cmd-Alt-Home)
* Navigation: navigate to matched expressions (Ctrl-B/Cmd-B inside attribute pattern)
* Highlighting: customizable colors (via Settings/Colors and Fonts)
* Highlighting: pinned expression markers (tooltip shows pin value in charge)
* Highlighting: a number of inspections, the list is available in Settings/Inspections
* Documentation: rule documentation popup shows FIRST/FOLLOWS/PSI content (Ctrl-Q/Cmd-J)
* Documentation: attribute documentation popup (Ctrl-Q/Cmd-J)
* [Live preview](TUTORIAL.md): open language live preview editor (Ctrl-Alt-P/Cmd-Alt-P)
* [Live preview](TUTORIAL.md): start/stop grammar evaluator highlighting (Ctrl-Alt-F7/Cmd-Alt-F7 in preview editor)
* Generator: generate parser/PSI code (Ctrl-Shift-G/Cmd-Shift-G)
* Generator: generate custom _parserUtilClass_ class
* Generator: generate \*.flex - JFlex lexer definition
* Generator: run JFlex generator on a \*.flex file
* Diagram: PSI tree diagram (UML plugin required)


Syntax overview
===============
See [Parsing Expression Grammar (PEG)](http://en.wikipedia.org/wiki/Parsing_expression_grammar) for basic syntax.
Use ::= for ← symbol. You can also use [ .. ] for optional sequences and { | | } for choices as these variants are popular in real-world grammars.
Grammar-Kit source code is the main example of Grammar-Kit application.
The grammar for BNF parser and PSI generation can be found [here](grammars/Grammar.bnf).

Here's how it may look like:

````
// Basic PEG BNF syntax

root_rule ::= rule_A rule_B rule_C rule_D                // sequence expression
rule_A ::= token | 'or_text' | "another_one"             // choice expression
rule_B ::= [ optional_token ] and_another_one?           // optional expression
rule_C ::= &required !forbidden                          // predicate expression
rule_D ::= { can_use_braces + (and_parens) * }           // grouping and repetition

// Grammar-Kit BNF syntax

{ generate=[psi="no"] }                                  // top-level global attributes
private left rule_with_modifier ::= '+'                  // rule modifiers
left rule_with_attributes ::= '?' {elementType=rule_D}   // rule attributes

private meta list ::= <<p>> (',' <<p>>) *                // meta rule with parameters
private list_usage ::= <<list rule_D>>                   // meta rule application
````

The basic syntax is extended with global attributes and rule attributes.
Attributes are specified by the list of *name=value* pairs enclosed in braces.
Rule attributes are placed right after the rule definition.
Global attributes are placed on top or separated from a rule definition with a semicolon.

Generator generates a static method for each BNF expression as follows:
```
static boolean rule_name(..)               // rule top level expression
static boolean rule_name_0(..)             // rule sub-expression
...                                        // ...
static boolean rule_name_N1_N2_..._NX      // rule sub-sub-...-sub-expression
```
Naming a rule like *rule_name_N1_N2_..._NX* shall be avoided.

With `generate=[parser-api="syntax"]`, the generator produces a Kotlin `object` instead of a Java class.
Each rule becomes a function taking `SyntaxGeneratedParserRuntime` instead of `PsiBuilder`:
```
fun rule_name(runtime_: SyntaxGeneratedParserRuntime, level_: Int): Boolean
```

One can specify an attribute for several rules at once in a global attributes block:

````
{
  extends(".*_expr")=expr        // applies to all .*_expr rules
  pin(".*_list(?:_\d+)*")=1      // applies to all .*_list rules and their sub-expressions
}
````

### Rule modifiers:

1. *private* (PSI tree): skip node creation and let its child nodes be included in its parent. 
2. *left* (PSI tree):  take an AST node on the left (previous sibling) and enclose it by becoming its parent. 
3. *inner* (PSI tree):  take an AST node on the left (previous sibling) and inject itself into it by becoming its child.
4. *upper* (PSI tree):  take the parent node and replace it by adopting all its children.

5. *meta* (parser):  a parametrized rule; its parse function can take other parse functions as parameters.
6. *external* (parser):  a rule with a hand-written parse function; no parsing code is generated. 
   
7. *fake* (PSI classes):  a rule for shaping the generated PSI classes; only PSI classes are generated.

Modifiers can be combined, *inner* should only be used together with *left*,
*private left* is equivalent to *private left inner*, 
*fake* should not be combined with *private*.

By default, rules are *public*, i.e. *non-private*, *non-fake*, etc.

### Meta rules & external expressions:
The external expression *<< ... >>* is simply an inline variant of an external rule. It can also be used to specify a meta rule along with arguments.

For example:

````
meta comma_separated_list ::= <<param>> ( ',' <<param>> ) *
option_list ::= <<comma_separated_list (OPTION1 | OPTION2 | OPTION3)>>
````

External rule expression syntax is the same as a body of external expression:

````
 external manually_parsed_rule ::= methodName param1 param2 ...
````

External expressions and external rules interpret double- and single-quoted strings differently.
Generally, anything that appears in an external expression after rule or method name is treated
as a parameter and passed "as is" except single-quoted strings which are unquoted first.
This helps to pass qualified enum constants, java expressions, etc.

Rule references in parameter list are implemented as [GeneratedParserUtilBase.Parser](src/org/intellij/grammar/parser/GeneratedParserUtilBase.java) instances.

### Tokens:
Explicit tokens are declared via _tokens_ global attribute, e.g. in *token_name=token_value* form. 
A token name is for the IElementType token constant, a token value is usually its string representation in single or double-quotes.

Tokens in grammar can be referenced by name or by value in single or double-quotes.
It is recommended to use values where possible for better readability.
Names can be used to resolve conflicts when there is an unquoted token value that also matches some rule.

Implicit tokens are tokens not specified via _tokens_ attribute.
Unquoted implicit tokens (aka keyword tokens) have names equals to their values.
Quoted implicit tokens (aka text-matched tokens) are slow because they are matched by text and not by an IElementType constant returned by a lexer.
Text-matched tokens can span more than one real token returned by the lexer.

Rules, tokens, and text-matched tokens have different colors.

### Attributes for error recovery and reporting:
* _pin_ (value: a number or pattern) tunes the parser to handle incomplete matches. 
A sequence matches if its prefix up to a pinned item matches.
On successfully reaching the pinned item the parser tries to match the rest items whether they match or not.
Pin value indicates the desired item by either a number *{pin=2}* or pattern  *{pin="rule_B"}*.
By default, the pin is applied to the top sequence expression. Sub-expressions can be included using a target pattern:
*{pin(".\*")=1}* applies to all sub-sequences.

* _recoverWhile_ (value: predicate rule) matches any number of tokens after the rule
matching completes with any result. This attribute helps the parser recover when an unmatched token
sequence is encountered. See [HOWTO section](HOWTO.md#22-using-recoverwhile-attribute) for more.

* _name_ (value: string) specifies a name for a rule to be used in error reports. For example, *name("_.*expr")=expression* changes
expression error messages to "&lt;expression&gt; required" instead of a long list of tokens.

### Generated parser structure:
The generator can split parser code into several classes for better support of large grammars.

In simple cases, a parser will consist just of several generated classes.

The actual error recovery and reporting code as well as the parser-based completion provider support code and the basic token matching code reside
in a _parserUtilClass_ class. It may be altered by specifying some other class that extends or mimics the original [GeneratedParserUtilBase](src/org/intellij/grammar/parser/GeneratedParserUtilBase.java).
There's no need to keep a copy of GeneratedParserUtilBase in a project, it is included in *IntelliJ Platform* since version 12.1.

When using `parser-api="syntax"`, the runtime is `SyntaxGeneratedParserRuntime` (from `com.intellij.platform.syntax.util.runtime`),
specified via `syntaxParserUtilObject` attribute. It replaces `GeneratedParserUtilBase` and uses `SyntaxTreeBuilder` instead of `PsiBuilder`.

The manual parsing code, i.e. _external_ rules must be implemented the same way as generated, by a static method in the _parserUtilClass_ class or any other class that will
be imported via _parserImports_ attribute like this:
````
{
  parserImports=["static org.sample.ManualParsing.*"]
}
````

### Lexer and PSI:
IElementType constants generated by the parser generator have to be recognized and returned by the lexer.
The JFlex-based lexer can be generated from a grammar that defines all the required tokens ( *Generate JFlex Lexer* menu).

*Run JFlex Generator* menu in a \*.flex file calls JFlex to generate lexer java code.
Keywords are picked right from usages while tokens like *string*, *identifier* and *comment* can be defined like this (from [TUTORIAL](TUTORIAL.md)):

````
{
  tokens=[
    ...
    comment='regexp://.*'
    number='regexp:\d+(\.\d*)?'
    id='regexp:\p{Alpha}\w*'
    string="regexp:('([^'\\]|\\.)*'|\"([^\"\\]|\\.)*\")"
    ...
  ]
  ...
}
````

While *Live Preview* mode supports full Java RegExp syntax and JFlex supports only a subset (see [JFlex documentation](http://jflex.de/manual.html#SECTION00053000000000000000))
Grammar-Kit tries to perform some obvious conversions.

The lexer can be provided separately or one can use the generated \*.flex file as a base.

Parser generator generates token types constants and PSI by default.
This can be switched off via *generateTokens* and *generatePSI* global boolean attributes respectively.
 
*elementType* rule attribute allows mixing the generated code and some existing hand-made PSI.

When using `parser-api="syntax"`, `SyntaxElementType` (from `com.intellij.platform.syntax`) replaces `IElementType` for composite elements.
Element type constants are generated as `val` declarations in a Kotlin `object` specified by `syntaxElementTypeHolderClass` attribute.

[jb:slack]: https://plugins.jetbrains.com/slack
[jb:x]: https://x.com/JBPlatform

Headless CLI
------------

Grammar-Kit ships a headless entry point at `org.intellij.grammar.Main` for build scripts and CI:

```
java -cp <grammar-kit-and-deps> org.intellij.grammar.Main <grammar-file> [options]
```

The grammar file can be a path or a glob pattern (e.g. `grammars/*.bnf`). Output and input directories can be set per-attribute either inside the grammar header or via CLI flags — flags mirror the attribute names:

| Flag                                             | Grammar attribute                       |
|--------------------------------------------------|-----------------------------------------|
| `--parser-output <path>`                         | `parserOutputPath`                      |
| `--psi-output <path>`                            | `psiOutputDir`                          |
| `--element-type-holder-output <path>`            | `elementTypeHolderOutputPath`           |
| `--syntax-element-type-holder-output <path>`     | `syntaxElementTypeHolderOutputPath`     |
| `--element-type-converter-factory-output <path>` | `elementTypeConverterFactoryOutputPath` |
| `--input-path <path>` (repeatable)               | `inputPath`                             |
| `--psi-input <path>` (repeatable)                | `psiInputPath`                          |

The new form needs a parser output directory: from `--parser-output` or from `parserOutputPath` in the grammar. Without one it stops with a usage error before generating anything.

**Setting paths in the grammar.** All seven path attributes can also be declared in the grammar header. Values are resolved relative to the BNF file's parent directory; an empty string is treated as unset. The IDE's *Generate Parser* action and the headless CLI honor the same attributes, so a grammar that pins its layout works the same way in both:

```
{
  parserClass="com.example.MyParser"
  parserOutputPath="../build/gen"          // where the parser file lands
  psiOutputDir="../build/gen-psi"          // PSI separated from parser
  elementTypeHolderOutputPath="../build/gen-types"

  inputPath=".."                           // where the IDE and the generator look up
                                           // the classes the grammar names
  psiInputPath=["../psi-src" "../util-src"] // optional override for psiImplUtilClass,
                                           // mixin, extends, stubClass and implements
}
```

Per-attribute documentation is available via Ctrl-Q / Cmd-J on the attribute name in the IDE.

**`psiOutputPath` is deprecated.** It predates the attributes above and keeps its old meaning: relative to the content root of the grammar, honored only in Kotlin (syntax-API) mode in the IDE, ignored in Java mode and by the CLI. Use `psiOutputDir`, which is relative to the grammar file's folder and works in both modes; it wins when both are set. The IDE marks `psiOutputPath` as deprecated, and generation prints a warning.

**Per-attribute precedence.** There is no single global output directory anymore: every path attribute is resolved on its own. A CLI flag overrides only the attribute it names and leaves every other grammar-declared path untouched.

**What an unset output path falls back to.** Output paths form a two-level chain rooted at `parserOutputPath`:

- `parserOutputPath` — when unset, the IDE infers it from the `parserClass` package, the same guess the IDE's *Generate Parser* action has always made. Grammars that declare no path attributes at all therefore keep generating exactly where they used to. The CLI does not infer it.
- `psiOutputDir` — falls back to `parserOutputPath`.
- `syntaxElementTypeHolderOutputPath` — falls back to `parserOutputPath`: the Kotlin parser references the syntax element types, so they stay with it.
- `elementTypeHolderOutputPath` and `elementTypeConverterFactoryOutputPath` — fall back to the *effective* `psiOutputDir`, i.e. to the PSI directory when one is set and to the parser directory otherwise. The `IElementType` artifacts reference the PSI, so they travel with it.

So passing only `--parser-output` puts every generated artifact in one directory, which is what most projects want.

**What the input paths do.** Input paths never affect where code is written. They bound the directory trees searched when the IDE and the generator look up the project classes the grammar names — `parserUtilClass`, `mixin`, `implements`, `psiImplUtilClass`, `extends` and friends. Each input path takes one folder or a list of folders, e.g. `psiInputPath=["../psi-src" "../util-src"]`; the lookup covers the union of the folders. They bound the project sources only: library classes, such as those of the IntelliJ SDK or of a jar, are always found.

- `psiInputPath` — covers `psiImplUtilClass`, `mixin`, `extends`, `stubClass` and `implements`; falls back to every folder of `inputPath`.
- `inputPath` — covers every other class attribute; **when unset it is the BNF file's own folder, not the whole project**. The lookup stays bounded on purpose, so that a generator which reads sources does not have to parse the whole project. Widen it if a referenced class lives outside that folder, for example `inputPath=".."` for a grammar in `<module>/grammars` with its classes in `<module>/src`. Include the folder of earlier generated PSI too when the grammar refers to it.
- Attributes that name *generated* classes (`parserClass`, `psiPackage`, `psiImplPackage`, the element-type holder classes) are resolved against their own output path instead, never against `inputPath`.

A class outside the input path is not seen, so the PSI methods, constructors or stub type it provides are not generated. This is not silent: the *Class outside the input path* inspection marks a `mixin`, `extends`, `stubClass`, `implements` or `psiImplUtilClass` value that names a project class outside the scope, with a quick fix that adds the source root of the class to `inputPath` (or to `psiInputPath` when the grammar sets it), keeping the folders already there — for an unset `inputPath` it writes `inputPath=["." "<root>"]`, so the grammar's folder stays in scope — and IDE generation prints a warning for it.

Only the IDE honors these scopes (as of now). The headless generator resolves classes from the classpath instead, so `--input-path` and `--psi-input` do not change what it generates — they exist so that a build script and a grammar header can be kept in sync and checked with `--strict-paths`. Both flags are repeatable, one folder each; the CLI folders replace the grammar's list as a whole.

**Conflict handling.** When the same attribute is set both on the CLI and in the grammar header with different values, the CLI value wins and a warning is printed to stderr:

```
warning: parserOutputPath: CLI value '/build/gen' overrides grammar value '/src/gen'
```

Pass `--strict-paths` to make such conflicts fatal (exit code 1) — useful for CI to catch drift between build scripts and grammar headers. Relative paths, of the grammar file and of the flags, are compared as absolute paths.

**Legacy form.** The old positional invocation `Main <output-dir> <grammars or patterns>` is still accepted but emits a deprecation warning. `<output-dir>` receives every artifact — parser, PSI and element-type holders — as before: it acts as a CLI value for every output attribute, so it wins over `parserOutputPath`, `psiOutputDir` and the other output attributes of the grammar, with the usual conflict warning (never fatal, the legacy form has no `--strict-paths`). Build tools that pass their own target folder, such as the Gradle Grammar-Kit plugin, therefore keep generating into it. New scripts should use the flag form.
