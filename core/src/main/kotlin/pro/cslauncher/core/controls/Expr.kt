package pro.cslauncher.core.controls

import kotlin.math.*

/**
 * Small arithmetic expression engine for imported control layouts (Pojav-family "dynamic positions" such as
 * `0.9 * ${screen_width} - ${width}` or `(px(40.0) / 100.0 * ${preferred_scale}) + ${margin}`).
 *
 * Grammar (recursive descent, left-associative except `^`):
 *   expr   := term (('+' | '-') term)*
 *   term   := power (('*' | '/' | '%') power)*
 *   power  := unary ('^' power)?
 *   unary  := ('+' | '-') unary | atom
 *   atom   := number | variable | name '(' expr (',' expr)* ')' | '(' expr ')'
 * Variables are written `${name}` (or bare identifiers). Unknown variables or functions are errors, never zero.
 * Expressions are parsed once and cached; evaluation is allocation-free apart from the variable lookup.
 */
object Expr {
    class ExprException(message: String) : IllegalArgumentException(message)

    sealed interface Node { fun eval(v: (String) -> Double?, f: Functions): Double }
    private class Num(val value: Double) : Node { override fun eval(v: (String) -> Double?, f: Functions) = value }
    private class Var(val name: String) : Node {
        override fun eval(v: (String) -> Double?, f: Functions) = v(name) ?: throw ExprException("Unknown variable \${$name}")
    }
    private class Neg(val a: Node) : Node { override fun eval(v: (String) -> Double?, f: Functions) = -a.eval(v, f) }
    private class Bin(val op: Char, val a: Node, val b: Node) : Node {
        override fun eval(v: (String) -> Double?, f: Functions): Double {
            val x = a.eval(v, f); val y = b.eval(v, f)
            return when (op) { '+' -> x + y; '-' -> x - y; '*' -> x * y; '/' -> x / y; '%' -> x % y; '^' -> x.pow(y); else -> error(op) }
        }
    }
    private class Call(val name: String, val args: List<Node>) : Node {
        override fun eval(v: (String) -> Double?, f: Functions): Double = f.call(name, DoubleArray(args.size) { args[it].eval(v, f) })
    }

    /** Functions available to expressions; `px`/`dp` depend on the screen density, the rest are plain maths. */
    open class Functions(private val density: Double = 1.0) {
        open fun call(name: String, a: DoubleArray): Double {
            fun need(n: Int) { if (a.size != n) throw ExprException("$name() takes $n argument(s)") }
            return when (name) {
                "px" -> { need(1); a[0] * density }
                "dp" -> { need(1); a[0] / density }
                "abs" -> { need(1); abs(a[0]) }; "sqrt" -> { need(1); sqrt(a[0]) }; "cbrt" -> { need(1); cbrt(a[0]) }
                "floor" -> { need(1); floor(a[0]) }; "ceil" -> { need(1); ceil(a[0]) }; "signum" -> { need(1); sign(a[0]) }
                "sin" -> { need(1); sin(a[0]) }; "cos" -> { need(1); cos(a[0]) }; "tan" -> { need(1); tan(a[0]) }
                "asin" -> { need(1); asin(a[0]) }; "acos" -> { need(1); acos(a[0]) }; "atan" -> { need(1); atan(a[0]) }
                "sinh" -> { need(1); sinh(a[0]) }; "cosh" -> { need(1); cosh(a[0]) }; "tanh" -> { need(1); tanh(a[0]) }
                "exp" -> { need(1); exp(a[0]) }; "log" -> { need(1); ln(a[0]) }; "log10" -> { need(1); log10(a[0]) }; "log2" -> { need(1); log2(a[0]) }
                "log1p" -> { need(1); ln1p(a[0]) }; "expm1" -> { need(1); expm1(a[0]) }
                "min" -> { need(2); min(a[0], a[1]) }; "max" -> { need(2); max(a[0], a[1]) }
                else -> throw ExprException("Unknown function $name()")
            }
        }
    }

    private val cache = object : LinkedHashMap<String, Node>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Node>?) = size > 512
    }

    fun parse(text: String): Node = synchronized(cache) { cache[text] } ?: Parser(text).parseAll().also { synchronized(cache) { cache[text] = it } }

    fun eval(text: String, vars: Map<String, Double>, functions: Functions = Functions()): Double {
        val r = parse(text).eval({ vars[it] }, functions)
        if (r.isNaN() || r.isInfinite()) throw ExprException("Expression \"$text\" is not a finite number")
        return r
    }

    /** Variable names referenced by an expression (used by import validation). */
    fun variables(text: String): Set<String> = buildSet {
        fun walk(n: Node) { when (n) { is Var -> add(n.name); is Neg -> walk(n.a); is Bin -> { walk(n.a); walk(n.b) }; is Call -> n.args.forEach(::walk); else -> {} } }
        walk(parse(text))
    }

    private class Parser(val s: String) {
        var i = 0
        fun parseAll(): Node {
            if (s.length > 4000) throw ExprException("Expression too long")
            val n = expr(0)
            ws(); if (i != s.length) throw ExprException("Unexpected '${s[i]}' at ${i + 1} in \"$s\"")
            return n
        }
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun peek(): Char? { ws(); return s.getOrNull(i) }
        private fun expr(depth: Int): Node {
            if (depth > 64) throw ExprException("Expression nested too deeply")
            var l = term(depth)
            while (true) { val c = peek(); if (c == '+' || c == '-') { i++; l = Bin(c, l, term(depth)) } else return l }
        }
        private fun term(depth: Int): Node {
            var l = power(depth)
            while (true) { val c = peek(); if (c == '*' || c == '/' || c == '%') { i++; l = Bin(c, l, power(depth)) } else return l }
        }
        private fun power(depth: Int): Node {
            val b = unary(depth)
            return if (peek() == '^') { i++; Bin('^', b, power(depth + 1)) } else b
        }
        private fun unary(depth: Int): Node = when (peek()) {
            '-' -> { i++; Neg(unary(depth + 1)) }
            '+' -> { i++; unary(depth + 1) }
            else -> atom(depth)
        }
        private fun atom(depth: Int): Node {
            val c = peek() ?: throw ExprException("Unexpected end of \"$s\"")
            return when {
                c == '(' -> { i++; val n = expr(depth + 1); expect(')'); n }
                c == '$' -> {
                    i++; expect('{')
                    val start = i; while (i < s.length && s[i] != '}') i++
                    if (i >= s.length) throw ExprException("Unclosed \${ in \"$s\"")
                    val name = s.substring(start, i).trim(); i++
                    if (name.isEmpty()) throw ExprException("Empty variable in \"$s\"")
                    Var(name)
                }
                c.isDigit() || c == '.' -> number()
                c.isLetter() || c == '_' -> {
                    val start = i; while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                    val name = s.substring(start, i)
                    if (peek() == '(') {
                        i++; val args = ArrayList<Node>()
                        if (peek() != ')') { args += expr(depth + 1); while (peek() == ',') { i++; args += expr(depth + 1) } }
                        expect(')'); Call(name, args)
                    } else when (name) { "pi" -> Num(PI); "e" -> Num(E); else -> Var(name) }
                }
                else -> throw ExprException("Unexpected '$c' at ${i + 1} in \"$s\"")
            }
        }
        private fun number(): Node {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i < s.length && (s[i] == 'e' || s[i] == 'E') && s.getOrNull(i + 1)?.let { it.isDigit() || it == '-' || it == '+' } == true) {
                i += 2; while (i < s.length && s[i].isDigit()) i++
            }
            return Num(s.substring(start, i).toDoubleOrNull() ?: throw ExprException("Bad number \"${s.substring(start, i)}\""))
        }
        private fun expect(c: Char) { if (peek() != c) throw ExprException("Expected '$c' at ${i + 1} in \"$s\""); i++ }
    }
}
