# Changelog

Versions follow this rule: a bug or security fix increments `0.0.X`, and new functionality
or new platform support increments `0.X.0`.

## [0.3.3] - 2027-01-02

### Fixed

- `@FastDiff` on a data class with a private or protected constructor and `@ConsistentCopyVisibility` generated an
  `applyDiff` that did not compile, because `copy` is as hidden as the constructor then. Such a class now gets
  everything but `applyDiff`.
- Generated code for a class or property marked `@Deprecated` repeated the warning at every use, which failed
  builds that treat warnings as errors.

## [0.3.2] - 2026-12-24

### Fixed

- `applyDiff` lost every `var` declared in the class body or inherited: `copy` starts those over, so
  the result still differed from `other`, and values not in the mask were reset. They are now carried
  across. A body property that generated code cannot assign is still left to the constructor.
- `@property:Bits(n)` was ignored on enums and nested types, which silently changed the layout.
- A huge `@Bits` on an enum wrapped around and passed the 64-bit check.
- `@FastDiff` on a class with `in` or `out` type parameters, or with a member extension property,
  generated code that did not compile. Extension properties are now left out of the diff.
- A `$` in the name of a nested `@Bitpack` property broke the generated message.
- `@Bitpack` on an `abstract`, `sealed` or `inner` class, `@Bitpack` on a `vararg`, `@FastDiff` on an
  inner class of a generic class, and two classes that generate the same file are now reported at the
  class, instead of failing in generated code or inside the processor.

### Documentation

- The nesting example said `Particle` takes 25 bits. It takes 24.

## [0.3.1] - 2026-12-22

### Fixed

- `@Bitpack` now escapes properties named with a Kotlin keyword (for example `` val `in`: Int ``)
  everywhere it refers to them. `unpack()`, `pack()`, the setters and the range checks wrote the bare
  name before, so the generated file failed to compile with syntax errors. The range-check message is
  unchanged (`in must be in 0..7, but was 8`). A new test compiles and round-trips such a class.
- `@FastDiff` now rejects a `protected` property, whether declared on the class or inherited from
  a superclass, with the same "cannot read" diagnostic and `@DiffIgnore` hint as a `private` one.
  It previously generated code that failed to compile with "Cannot access ... it is protected".
  An `override` with no visibility modifier is treated as protected when the property it overrides
  is, matching Kotlin's own rule.

### Changed

- The README setup snippet now names Kotlin 2.5.0 and KSP 2.3.15, the versions Boron is built and tested with.
- Source directories now follow the `dev.omakasekim.boron` package names instead of the old
  `dev/aetherx86` paths.

## [0.3.0] - 2026-11-26

### Added

- `@FastDiff` now generates zero-allocation mask helpers: `Foo.changed(other)`, `FooDiff.count(mask)`,
  `FooDiff.has(mask, flag)`, `FooDiff.hasAny(mask, flags)`, `FooDiff.hasAll(mask, flags)`, and an
  `inline fun FooDiff.forEach(mask, action)` for allocation-free iteration over changed property names.
- `@Bitpack` now generates zero-allocation bitwise diffing directly on packed values via
  `PackedFoo.diffMask(other)` (using a single `xor` fast path without unpacking objects).
- `@Bitpack` now generates a `Companion` on `PackedFoo` with `BITS`, wire-safe zero-allocation
  `isValid(raw)` (verifying unused high bits, non-nullable and nullable enum bounds, and recursively
  validating nested `@Bitpack` fields), `fromRaw(raw)`, and `fromRawOrNull(raw)`.
- Upgraded KSP to `2.3.14`, Gradle wrapper to `9.9.2`, `actions/setup-java` to `6.3.0`, added Korean
  documentation (`README.ko.md`), and enabled automatic `main` push and pull-request CI triggers.

## [0.2.0] - 2026-11-20

### Added

- `@Bitpack` supports `Char`, `UByte`, `UShort`, `UInt` and `ULong` (width set with `@Bits`, range
  checked as unsigned), `Float` and `Double` (stored as their exact 32 or 64 raw IEEE 754 bits, NaN
  payloads and `-0.0` included), and nullable enum classes (code 0 is null, each entry is its ordinal
  plus one, so the default width grows by a code when needed).
- `@Bitpack` classes can contain other `@Bitpack` classes from the same module. A nested property is
  embedded as its packed bits, defaults to the nested class's width and may be given more with `@Bits`
  as room to grow. A nested property `inner` also gets an `innerPacked` getter and a `withInner`
  overload taking the packed form, and neither builds an object. Nesting works to any depth.
- Compile errors at the offending property for: a `@Bitpack` class that contains itself (the message
  shows the loop, such as `A -> B -> A`), a nested class that cannot be packed (with its own reason), a
  public class with an internal nested type, a nested property narrower than its type, private or
  protected `@Bitpack` properties and constructors, a `@Bitpack` property named `raw` or whose getter or
  `with` function clashes with another's, two `@FastDiff` properties that map to one constant name (such
  as `fooBar` and `foo_bar`) and a `@FastDiff` property named `all`, which would clash with `ALL`.
- A differential test compiles 48 random `@Bitpack` layouts and 40 random `@FastDiff` classes with the
  real processor and compiler, runs the generated code and compares every packed value, getter, `with`
  result, range check, mask and `applyDiff` result with an independent reference model.

### Fixed

- `@FastDiff` followed type aliases only by name, so a property typed `typealias Celsius = Double`
  reported NaN as changed on every comparison and an alias of `IntArray` compared by identity. Aliases
  are now expanded first.
- `@FastDiff` compared an `Array` of arrays, such as `Array<IntArray>`, by the identity of the inner
  arrays. `Array` properties now use `contentDeepEquals`.
- `@FastDiff` compared `UByteArray`, `UShortArray`, `UIntArray` and `ULongArray` by identity. They now
  compare by contents, and the generated functions opt in to `ExperimentalUnsignedTypes`.

## 0.1.0

First release.

- `@FastDiff` generates a zero-allocation bit mask of the properties that differ between two
  instances, plus named constants and `applyDiff` for data classes.
- `@Bitpack` generates a value class that stores a class's properties packed into one `Long`.
- Clear compile errors at the source of a problem, and incremental, multi-round processing.
