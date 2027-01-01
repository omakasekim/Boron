package dev.omakasekim.boron.processor

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.configureKsp
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Shapes of classes that used to be compared wrongly or to break the generated file. */
@OptIn(ExperimentalCompilerApi::class)
class RobustnessTest {
    private fun compile(source: String, strict: Boolean = false): JvmCompilationResult = KotlinCompilation().apply {
        sources = listOf(SourceFile.kotlin("Input.kt", "package test\nimport dev.omakasekim.boron.*\n$source"))
        inheritClassPath = true
        allWarningsAsErrors = strict
        messageOutputStream = OutputStream.nullOutputStream()
        kotlincArguments = listOf("-Xexplicit-api=warning")
        configureKsp { symbolProcessorProviders += BoronProcessorProvider() }
    }.compile()

    /** Compiles [source], which defines `fun check()`, and runs it. */
    private fun assertRuns(source: String) {
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        try {
            result.classLoader.loadClass("test.InputKt").getMethod("check").invoke(null)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw AssertionError(e.targetException.message, e.targetException)
        }
    }

    private fun assertRejected(source: String, needle: String) {
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertTrue(needle in result.messages, result.messages)
        assertTrue("Exception:" !in result.messages, result.messages)
    }

    @Test
    fun applyDiffCarriesPropertiesDeclaredInTheBody() = assertRuns(
        """
        open class Base { var inherited: String = "" }
        @FastDiff data class Player(val id: Int) : Base() {
            var score: Int = 0
            var seen: Int = 0
                private set
            val double: Int get() = score * 2
            fun see() { seen++ }
        }
        fun check() {
            val before = Player(1).apply { score = 5; inherited = "a" }
            val after = Player(1).apply { score = 9; inherited = "b" }
            val mask = before.diffMask(after)
            require(PlayerDiff.names(mask).toSet() == setOf("score", "double", "inherited")) { PlayerDiff.names(mask).toString() }
            val applied = before.applyDiff(after, mask)
            require(applied.diffMask(after) == 0) { "still differs in " + PlayerDiff.names(applied.diffMask(after)) }
            val untouched = before.applyDiff(after, 0)
            require(untouched.score == 5 && untouched.inherited == "a") { "lost " + untouched.score }
            require(before.score == 5) { "the original changed" }
            require(before.applyDiff(after, PlayerDiff.SCORE).inherited == "a")
        }
        """,
    )

    @Test
    fun genericClassesMayDeclareVariance() = assertRuns(
        """
        interface Sink<in T>
        @FastDiff data class Box<out T, in S : Any>(val value: T, val n: Int, val sink: Sink<S>? = null)
        fun check() {
            val a = Box<Double, String>(Double.NaN, 1)
            require(a.diffMask(Box(Double.NaN, 2)) == BoxDiff.N)
            require(a.applyDiff(Box(2.0, 3), BoxDiff.VALUE) == Box<Double, String>(2.0, 1))
        }
        """,
    )

    @Test
    fun extensionPropertiesAreNotPartOfTheValue() = assertRuns(
        """
        @FastDiff class Scope(val a: Int) { val Int.scaled: Int get() = this * a }
        fun check() {
            require(Scope(1).diffMask(Scope(2)) == ScopeDiff.A)
            require(ScopeDiff.ALL == 1)
        }
        """,
    )

    @Test
    fun varargPropertiesAreComparedByContents() {
        assertRuns(
            """
            @FastDiff class V(vararg val ints: Int)
            @FastDiff class S(vararg val names: String)
            @FastDiff class D(vararg val ratios: Double)
            fun check() {
                require(V(1, 2).diffMask(V(1, 2)) == 0) { "ints" }
                require(V(1, 2).diffMask(V(1, 3)) == 1) { "ints" }
                require(S("a").diffMask(S("a")) == 0) { "names" }
                require(D(Double.NaN).diffMask(D(Double.NaN)) == 0) { "ratios" }
            }
            """,
        )
        assertRejected("@Bitpack class V(@Bits(3) vararg val x: Int)", "x is a vararg")
    }

    @Test
    fun aDataClassWithoutAnAccessibleCopyStillGetsItsDiff() = assertRuns(
        """
        @FastDiff data class Money private constructor(val cents: Int) {
            companion object { fun of(cents: Int) = Money(cents) }
        }
        fun check() { require(Money.of(1).changed(Money.of(2))) }
        """,
    )

    @Test
    fun unusualPropertyNamesWork() = assertRuns(
        """
        @Bitpack data class In(@Bits(2) val v: Int)
        @FastDiff @Bitpack data class Odd(
            @Bits(3) val `two words`: Int,
            @Bits(3) val `a${'$'}raw`: Int,
            @Bits(3) val value: Int,
            @Bits(3) val other: Int,
            @Bits(3) val mask: Int,
            val `in${'$'}raw`: In,
            @Bits(3) val delta: Int,
        )
        fun check() {
            val a = Odd(1, 2, 3, 4, 5, In(3), 6)
            require(a.pack().unpack() == a)
            require(a.diffMask(a.copy(mask = 1, other = 1)) == (OddDiff.MASK or OddDiff.OTHER))
            require(a.applyDiff(a.copy(value = 0), OddDiff.ALL) == a.copy(value = 0))
            require(a.pack().diffMask(a.copy(delta = 1).pack()) == 64)
            val e = runCatching { a.copy(`a${'$'}raw` = 9).pack() }.exceptionOrNull()!!
            require(e.message!!.startsWith("a\${'$'}raw must be in 0..7")) { e.message!! }
            val n = runCatching { a.pack().`withIn${'$'}raw`(PackedIn(99)) }.exceptionOrNull()!!
            require(n.message!!.startsWith("in\${'$'}raw is 2 bits wide")) { n.message!! }
        }
        """,
    )

    @Test
    fun classesWhoseGeneratedNamesClashAreReported() {
        assertRejected(
            """
            class Outer { @FastDiff data class Inner(val a: Int) }
            @FastDiff data class Outer_Inner(val a: Int)
            """,
            "Outer_InnerDiff",
        )
        assertRejected(
            """
            class Outer { @Bitpack data class Inner(val a: Boolean) }
            @Bitpack data class Outer_Inner(val a: Boolean)
            """,
            "PackedOuter_Inner",
        )
    }

    @Test
    fun aWidthWrittenOnThePropertyIsNotIgnored() = assertRuns(
        """
        enum class Mode { A, B, C }
        @Bitpack data class P(@property:Bits(5) val mode: Mode, val on: Boolean)
        fun check() { require(PackedP.BITS == 6) { "width is " + PackedP.BITS } }
        """,
    )

    @Test
    fun anOverrideOfAProtectedPropertyIsReported() = assertRejected(
        """
        abstract class Base { protected abstract val a: Int }
        @Bitpack class P(@Bits(3) override val a: Int) : Base()
        """,
        "cannot read the protected property a of P",
    )

    @Test
    fun classesThatCannotBeConstructedAreReported() {
        assertRejected("@Bitpack abstract class P(@Bits(3) val a: Int)", "but P is abstract")
        assertRejected("@Bitpack sealed class P(@Bits(3) val a: Int)", "but P is sealed")
        assertRejected("class O { @Bitpack inner class P(@Bits(3) val a: Int) }", "but P is inner")
    }

    @Test
    fun aHugeWidthDoesNotWrapAround() = assertRejected(
        """
        enum class Mode { A, B }
        @Bitpack data class P(val on: Boolean, @Bits(Int.MAX_VALUE) val mode: Mode)
        """,
        "@Bitpack properties of P need more than 64 bits",
    )

    @Test
    fun innerAndNestedClassesGetADiff() {
        assertRuns(
            """
            class O { @FastDiff inner class P(val a: Int) }
            class G<T> { @FastDiff class P(val a: Int) }
            fun check() {
                require(O().P(1).diffMask(O().P(2)) == 1)
                require(G.P(1).diffMask(G.P(1)) == 0)
            }
            """,
        )
        assertRejected("class O<T> { @FastDiff inner class P(val a: T) }", "an inner class of the generic class O")
    }

    /** The table of the README, row by row. The other rows are covered by ProcessorTest. */
    @Test
    fun theReadmeDiagnosticsAreTrue() {
        for ((source, needle) in listOf(
            "@FastDiff data class C(val fooBar: Int, val foo_bar: Int)" to
                "properties fooBar and foo_bar both generate the constant CDiff.FOO_BAR",
            "@FastDiff data class C(val all: Int, val x: Int)" to
                "would generate the constant CDiff.ALL, which is reserved",
            "@Bitpack data class R(@Bits(3) val raw: Int)" to
                "would generate PackedR.raw, which clashes with the property that holds the packed bits",
            "@Bitpack data class P(@Bits(3) private val x: Int)" to "generated code cannot read the private property x",
            "@Bitpack data class P private constructor(@Bits(3) val x: Int)" to "the constructor of P is private",
            "@Bitpack data class W(@Bits(16) val f: Float)" to
                "f is a Float, which is stored as all 32 of its IEEE 754 bits",
            "@Bitpack internal data class In(@Bits(3) val x: Int)\n@Bitpack class Out(internal val inner: In)" to
                "Out is public, but its @Bitpack property inner has an internal type",
            "@Bitpack data class A(val b: B)\n@Bitpack data class B(val a: A)" to
                "@Bitpack property a makes A contain itself (A -> B -> A)",
        )) assertRejected(source, needle)
    }

    /** Every example of the README, compiled and run as it is written there. */
    @Test
    fun theReadmeExamplesAreTrue() = assertRuns(
        """
        @FastDiff
        data class AccountState(val nonce: Long, val balance: Long, val codeHash: String)
        enum class Material { EMPTY, SAND, WATER, STONE, FIRE }
        enum class Single { ONLY }
        @Bitpack
        data class Particle(
            val material: Material,
            @Bits(8) val variation: Int,
            @Bits(12, signed = true) val velocity: Int,
            val active: Boolean,
        )
        @Bitpack
        data class Scalars(
            @Bits(7) val ascii: Char,
            @Bits(3) val tiny: UByte,
            @Bits(16) val word: UShort,
            @Bits(5) val count: UInt,
            @Bits(1) val bit: ULong,
            val ratio: Float,
        )
        @Bitpack
        data class OptionalMaterial(val material: Material?, val single: Single?, val flag: Boolean)
        @Bitpack
        data class Position(@Bits(10, signed = true) val x: Int, @Bits(10, signed = true) val y: Int)
        @Bitpack
        data class Cell(val particle: Particle, @Bits(24) val spare: Position, val visible: Boolean)

        fun check() {
            val before = AccountState(1, 100, "a")
            val after = AccountState(1, 90, "a")
            var charged = false
            val mask = before.diffMask(after)
            if (mask and AccountStateDiff.BALANCE != 0) charged = true
            require(charged && AccountStateDiff.names(mask) == listOf("balance"))
            require(before.applyDiff(after, mask) == after)

            val particle = Particle(Material.WATER, 200, 17, true)
            val packed: PackedParticle = particle.pack()
            require(packed.velocity == 17)
            val moved = packed.withVelocity(-300)
            require(moved.velocity == -300 && moved.withVelocity(17) == packed)
            require(PackedParticle.BITS == 24 && PackedParticle_BITS == 24) { "Particle is " + PackedParticle.BITS }
            require(PackedOptionalMaterial.BITS == 5 && PackedScalars.BITS == 64)

            val cell = Cell(particle, Position(-512, 511), true).pack()
            require(cell.particle == particle && cell.particlePacked == packed)
            require(cell.withParticle(moved).particle.velocity == -300)
            require(cell.withParticle(particle) == cell)
            require(PackedCell.fromRawOrNull(cell.raw) == cell && PackedCell.fromRawOrNull(-1L) == null)
        }
        """,
    )

    /** `copy` is as private as the constructor then, so there is nothing that `applyDiff` could call. */
    @Test
    fun aDataClassWithAPrivateCopyIsComparedButNotCopied() {
        val body = """(val id: Int, val name: String) {
            companion object { fun of(id: Int, name: String) = User(id, name) }
        }
        fun check() = require(User.of(1, "a").diffMask(User.of(1, "b")) == UserDiff.NAME)
        """
        assertRuns("@ConsistentCopyVisibility @FastDiff data class User private constructor$body")
        assertRuns("@ConsistentCopyVisibility @FastDiff data class User protected constructor$body")
    }

    @Test
    fun aDataClassWhoseCopyIsVisibleStillGetsApplyDiff() {
        val check = """
        fun check() {
            val a = User.of(1, "a")
            require(a.applyDiff(User.of(2, "b"), UserDiff.NAME) == User.of(1, "b"))
        }
        """
        val body = "(val id: Int, val name: String) { companion object { fun of(id: Int, name: String) = User(id, name) } }"
        assertRuns("@ExposedCopyVisibility @FastDiff data class User private constructor$body$check")
        assertRuns("@ConsistentCopyVisibility @FastDiff data class User internal constructor$body$check")
    }

    /** The warning is for whoever uses the class. In generated code nobody can do anything about it. */
    @Test
    fun deprecatedClassesAndPropertiesPassABuildWithoutWarnings() {
        val result = compile(
            """
            @Deprecated("use Account") @FastDiff @Bitpack
            public data class User(@Bits(8) public val id: Int, @Deprecated("unused") public val on: Boolean)
            """,
            strict = true,
        )
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
    }
}
