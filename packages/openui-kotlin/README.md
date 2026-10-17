# openui-kotlin

An OpenUI Lang 1.0 client in plain Kotlin: the parser, the streaming reader, the evaluator, state and actions, and
the incremental edit merge. It has no Android code, so it runs and is tested on the JVM, and the Android app uses it
as a library. It is written against the [OpenUI specification](spec/README.md) and checked with the specification's
own conformance fixtures.

## What it does

```kotlin
val library = Library.parse(librarySpecJson)          // the LibrarySpec: components, positional props, functions, actions
val parser = OpenUiParser(library)

parser.push(chunk)                                    // as the model streams
val page = parser.program().render(final = false)     // a valid page after every chunk
parser.end()                                          // the host's signal that the stream is over
val tree = parser.program().render()                  // page.root is a Component tree, page.errors the reports

val session = Session(library)                       // a program on screen: state, queries, forms, events
session.push(text); session.end()
session.type("search", "late")                        // a bound $variable takes the text
session.click("saveBtn")                              // actions run in order and reach onEvent
```

- `OpenUiParser`, `Program`, `Rendered`: reading and evaluating, with the errors of language.md section 8 in the shape
  of section 8.3.
- `Session`: state, two-way bindings, form fields, query re-runs, mutations, and the events the host receives.
- `Editing.merge`: the patch merge of section 7.
- `Serializer`: a rendered tree back to text (section 9.2).
- `Validation`: the form validation rules (section 5.4).
- `Messages`: the stored-message markers of prompt.md section 7.

## Checks

```bash
./gradlew test
```

`ConformanceTest` runs every case of `spec/fixtures/1.0` at both levels of its README: the program cases (parse,
stream, evaluate, edit) and the interaction cases (click, type, tools), plus validation and the round trip. 59 cases pass.
`CoreTest` adds what the fixtures only touch: streaming equals parsing at every split point of every fixture
program, the JavaScript number and equality rules, the message markers, and 3,000 random texts that must never throw.
`OPENUI_FIXTURES` points the tests at another fixture folder, for a newer version of the spec.

## What is not here yet

- The system prompt. It is generated from a LibrarySpec, and the generator lives in OpenUI's TypeScript. Medra
  generates it once in the pnpm workspace and ships the text, so this module does not need to.
- `library.extend()`, MCP tool resolution, refresh timers on queries and the `__openui_*` fetch-state keys.
- The error-list emission rules of section 8.3 (clear on stream start, emit only on change). They belong to the host
  that shows the errors, and `Rendered.errors` has what it needs.
- Sorting uses the JVM's root collation for `localeCompare`. It agrees with the fixtures, but another locale's
  collation may order some strings differently from a browser.

## Where it differs from the TypeScript reference

Compared against the reference over 6,000 generated programs with realistic mistakes, the results match except where
this module follows the spec instead:

- Reachability is static and includes the arguments of queries and mutations.
- A component inside a computed expression is validated like any other.
- Errors are reported on every evaluated path, so a rule reached twice can list its error twice.
- A text cut off mid-string keeps enum values only in the reference; here they are checked once the text is final.
- A rule that refers to itself, with no `root`, is shown once rather than expanded one level.
