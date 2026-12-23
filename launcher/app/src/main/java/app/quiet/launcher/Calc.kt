package app.quiet.launcher

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.pow

/** Small offline calculator for the search bar: + - * / % ^ and parentheses. */
object Calc {
    fun eval(input: String): String? {
        val s = input.replace('×', '*').replace('÷', '/').replace('−', '-').replace(",", "").filterNot { it.isWhitespace() }
        if (s.none { it.isDigit() } || s.none { it in "+-*/^%" } || s.toDoubleOrNull() != null) return null
        return try {
            val p = Parser(s)
            val v = p.sum()
            if (p.i != s.length || v.isNaN() || v.isInfinite()) null
            else BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString()
        } catch (_: Exception) { null }
    }

    private class Parser(val s: String) {
        var i = 0
        fun eat(c: Char) = (i < s.length && s[i] == c).also { if (it) i++ }

        fun sum(): Double {
            var v = product()
            while (true) v = if (eat('+')) v + product() else if (eat('-')) v - product() else return v
        }

        fun product(): Double {
            var v = unary()
            while (true) v = if (eat('*')) v * unary() else if (eat('/')) v / unary() else return v
        }

        fun unary(): Double = if (eat('-')) -unary() else if (eat('+')) unary() else power()

        fun power(): Double {
            var v = atom()
            while (eat('%')) v /= 100
            return if (eat('^')) v.pow(unary()) else v
        }

        fun atom(): Double {
            if (eat('(')) return sum().also { require(eat(')')) }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }
    }
}
