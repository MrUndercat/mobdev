package io.github.mobdev

class SimpleCalculator {

    private var accumulator: Double = 0.0
    private var pendingOperator: Char? = null
    private var operandString: String = ""
    private var error: Boolean = false
    private var freshResult: Boolean = false

    fun displayText(): String = when {
        error -> ERROR_LABEL
        operandString.isNotEmpty() -> operandString
        else -> formatDouble(accumulator)
    }

    fun onDigit(d: Int) {
        require(d in 0..9)
        if (error) return
        if (freshResult) {
            freshResult = false
            operandString = ""
            pendingOperator = null
            accumulator = 0.0
        }
        if (operandString == "0" && d == 0) return
        if (operandString == "0" && d != 0) {
            operandString = d.toString()
            return
        }
        operandString += d.toString()
    }

    fun onDecimal() {
        if (error) return
        if (freshResult) {
            freshResult = false
            operandString = ""
            pendingOperator = null
            accumulator = 0.0
        }
        if (operandString.contains('.')) return
        operandString = if (operandString.isEmpty()) "0." else operandString + "."
    }

    fun onOperator(op: Char) {
        if (error) return
        require(op in OPERATORS)
        if (freshResult) {
            freshResult = false
        }
        val right = operandString.toDoubleOrNull()
        when {
            pendingOperator != null && operandString.isNotEmpty() && right != null -> {
                if (!applyPending(right)) return
                operandString = ""
                pendingOperator = op
            }
            pendingOperator != null && operandString.isEmpty() -> {
                pendingOperator = op
            }
            operandString.isNotEmpty() && right != null -> {
                accumulator = right
                operandString = ""
                pendingOperator = op
            }
            else -> {
                pendingOperator = op
            }
        }
    }

    fun onEquals() {
        if (error) return
        val op = pendingOperator ?: return
        val right = when {
            operandString.isNotEmpty() -> operandString.toDoubleOrNull() ?: return
            else -> accumulator
        }
        if (!applyPendingWithOperator(op, right)) return
        pendingOperator = null
        operandString = ""
        freshResult = true
    }

    fun onClear() {
        accumulator = 0.0
        pendingOperator = null
        operandString = ""
        error = false
        freshResult = false
    }

    fun saveState(): CalculatorState = CalculatorState(
        accumulator = accumulator,
        pendingOperator = pendingOperator,
        operandString = operandString,
        error = error,
        freshResult = freshResult,
    )

    fun restoreState(state: CalculatorState) {
        accumulator = state.accumulator
        pendingOperator = state.pendingOperator
        operandString = state.operandString
        error = state.error
        freshResult = state.freshResult
    }

    private fun applyPending(right: Double): Boolean {
        val op = pendingOperator ?: return true
        return applyPendingWithOperator(op, right)
    }

    private fun applyPendingWithOperator(op: Char, right: Double): Boolean {
        val left = accumulator
        val result = when (op) {
            '+' -> left + right
            '-' -> left - right
            '*' -> left * right
            '/' -> if (right == 0.0) {
                error = true
                return false
            } else {
                left / right
            }
            else -> return true
        }
        accumulator = result
        return true
    }

    companion object {
        const val ERROR_LABEL = "Error"
        private val OPERATORS = charArrayOf('+', '-', '*', '/')

        fun isOperatorChar(c: Char): Boolean = c in OPERATORS

        fun formatDouble(value: Double): String {
            if (value.isNaN() || value.isInfinite()) return value.toString()
            return if (value == value.toLong().toDouble()) {
                value.toLong().toString()
            } else {
                value.toString().trimEnd('0').trimEnd('.')
            }
        }
    }
}

data class CalculatorState(
    val accumulator: Double,
    val pendingOperator: Char?,
    val operandString: String,
    val error: Boolean,
    val freshResult: Boolean,
)
