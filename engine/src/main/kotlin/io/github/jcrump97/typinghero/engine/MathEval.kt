package io.github.jcrump97.typinghero.engine

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Evaluates arithmetic for `{math:...}`: + - * / % ^, parentheses, unary minus, decimals.
 * Commas used as thousands separators are ignored.
 */
object MathEval {
    class MathException(message: String) : Exception(message)

    fun evaluate(expression: String): Double {
        val p = Parser(expression.replace(",", ""))
        val v = p.parseExpression()
        p.skipSpaces()
        if (!p.atEnd()) throw MathException("Unexpected '${p.peek()}'")
        if (v.isNaN() || v.isInfinite()) throw MathException("Not a finite number")
        return v
    }

    /** Formats without a trailing ".0"; rounds to [decimals] places when given, otherwise up to 10. */
    fun format(value: Double, decimals: Int? = null): String {
        val bd = BigDecimal.valueOf(value)
        return if (decimals != null) {
            bd.setScale(decimals.coerceIn(0, 10), RoundingMode.HALF_UP).toPlainString()
        } else {
            val s = bd.setScale(10, RoundingMode.HALF_UP).stripTrailingZeros()
            if (s.signum() == 0) "0" else s.toPlainString()
        }
    }

    private class Parser(val s: String) {
        var i = 0

        fun atEnd() = i >= s.length
        fun peek() = s[i]
        fun skipSpaces() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun parseExpression(): Double {
            var v = parseTerm()
            while (true) {
                skipSpaces()
                if (atEnd()) return v
                when (peek()) {
                    '+' -> { i++; v += parseTerm() }
                    '-' -> { i++; v -= parseTerm() }
                    else -> return v
                }
            }
        }

        fun parseTerm(): Double {
            var v = parseFactor()
            while (true) {
                skipSpaces()
                if (atEnd()) return v
                when (peek()) {
                    '*', 'x', '×' -> { i++; v *= parseFactor() }
                    '/', '÷' -> {
                        i++
                        val d = parseFactor()
                        if (d == 0.0) throw MathException("Division by zero")
                        v /= d
                    }
                    '%' -> {
                        i++
                        val d = parseFactor()
                        if (d == 0.0) throw MathException("Division by zero")
                        v %= d
                    }
                    else -> return v
                }
            }
        }

        fun parseFactor(): Double {
            val base = parseUnary()
            skipSpaces()
            if (!atEnd() && peek() == '^') {
                i++
                return Math.pow(base, parseFactor())
            }
            return base
        }

        fun parseUnary(): Double {
            skipSpaces()
            if (atEnd()) throw MathException("Expression ends early")
            return when (peek()) {
                '-' -> { i++; -parseUnary() }
                '+' -> { i++; parseUnary() }
                '(' -> {
                    i++
                    val v = parseExpression()
                    skipSpaces()
                    if (atEnd() || peek() != ')') throw MathException("Missing ')'")
                    i++
                    v
                }
                else -> parseNumber()
            }
        }

        fun parseNumber(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i) throw MathException("Expected a number")
            return s.substring(start, i).toDoubleOrNull() ?: throw MathException("Bad number")
        }
    }
}
