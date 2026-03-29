package io.github.mobdev

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private val calculator = SimpleCalculator()
    private lateinit var display: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_main)
        display = findViewById(R.id.display)
        savedInstanceState?.let { restoreState(it) }
        wireButtons()
        refreshDisplay()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val s = calculator.saveState()
        outState.putDouble(KEY_ACCUMULATOR, s.accumulator)
        outState.putString(KEY_PENDING_OP, s.pendingOperator?.toString())
        outState.putString(KEY_OPERAND, s.operandString)
        outState.putBoolean(KEY_ERROR, s.error)
        outState.putBoolean(KEY_FRESH_RESULT, s.freshResult)
    }

    private fun restoreState(bundle: Bundle) {
        val opChar = bundle.getString(KEY_PENDING_OP)?.firstOrNull()
        val pending = opChar?.takeIf { SimpleCalculator.isOperatorChar(it) }
        val state = CalculatorState(
            accumulator = bundle.getDouble(KEY_ACCUMULATOR),
            pendingOperator = pending,
            operandString = bundle.getString(KEY_OPERAND, ""),
            error = bundle.getBoolean(KEY_ERROR),
            freshResult = bundle.getBoolean(KEY_FRESH_RESULT),
        )
        calculator.restoreState(state)
    }

    private fun wireButtons() {
        fun digit(id: Int, d: Int) {
            findViewById<MaterialButton>(id).setOnClickListener {
                calculator.onDigit(d)
                refreshDisplay()
            }
        }
        digit(R.id.btn_0, 0)
        digit(R.id.btn_1, 1)
        digit(R.id.btn_2, 2)
        digit(R.id.btn_3, 3)
        digit(R.id.btn_4, 4)
        digit(R.id.btn_5, 5)
        digit(R.id.btn_6, 6)
        digit(R.id.btn_7, 7)
        digit(R.id.btn_8, 8)
        digit(R.id.btn_9, 9)

        findViewById<MaterialButton>(R.id.btn_dot).setOnClickListener {
            calculator.onDecimal()
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_clear).setOnClickListener {
            calculator.onClear()
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_add).setOnClickListener {
            calculator.onOperator('+')
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_sub).setOnClickListener {
            calculator.onOperator('-')
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_mul).setOnClickListener {
            calculator.onOperator('*')
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_div).setOnClickListener {
            calculator.onOperator('/')
            refreshDisplay()
        }
        findViewById<MaterialButton>(R.id.btn_equals).setOnClickListener {
            calculator.onEquals()
            refreshDisplay()
        }
    }

    private fun refreshDisplay() {
        display.text = calculator.displayText()
    }

    companion object {
        private const val KEY_ACCUMULATOR = "calc_acc"
        private const val KEY_PENDING_OP = "calc_op"
        private const val KEY_OPERAND = "calc_operand"
        private const val KEY_ERROR = "calc_error"
        private const val KEY_FRESH_RESULT = "calc_fresh"
    }
}
