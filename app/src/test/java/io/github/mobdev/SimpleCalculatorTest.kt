package io.github.mobdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleCalculatorTest {

    @Test
    fun addition() {
        val c = SimpleCalculator()
        digit(c, 2)
        c.onOperator('+')
        digit(c, 2)
        c.onEquals()
        assertEquals(4.0, c.saveState().accumulator, EPS)
        assertEquals("4", c.displayText())
    }

    @Test
    fun chainedAddition() {
        val c = SimpleCalculator()
        digit(c, 1)
        c.onOperator('+')
        digit(c, 2)
        c.onOperator('+')
        assertEquals(3.0, c.saveState().accumulator, EPS)
        digit(c, 3)
        c.onEquals()
        assertEquals(6.0, c.saveState().accumulator, EPS)
    }

    @Test
    fun multiplicationAndSubtraction() {
        val c = SimpleCalculator()
        digit(c, 5)
        c.onOperator('*')
        digit(c, 4)
        c.onEquals()
        assertEquals(20.0, c.saveState().accumulator, EPS)
        c.onOperator('-')
        digit(c, 1)
        c.onEquals()
        assertEquals(19.0, c.saveState().accumulator, EPS)
    }

    @Test
    fun division() {
        val c = SimpleCalculator()
        digit(c, 1)
        c.onOperator('/')
        digit(c, 4)
        c.onEquals()
        assertEquals(0.25, c.saveState().accumulator, EPS)
    }

    @Test
    fun divisionByZeroShowsError() {
        val c = SimpleCalculator()
        digit(c, 1)
        c.onOperator('/')
        digit(c, 0)
        c.onEquals()
        assertEquals(SimpleCalculator.ERROR_LABEL, c.displayText())
        assertTrue(c.saveState().error)
    }

    @Test
    fun clearAfterError() {
        val c = SimpleCalculator()
        digit(c, 1)
        c.onOperator('/')
        digit(c, 0)
        c.onEquals()
        c.onClear()
        assertEquals("0", c.displayText())
        digit(c, 3)
        assertEquals("3", c.displayText())
    }

    @Test
    fun decimalInput() {
        val c = SimpleCalculator()
        digit(c, 1)
        c.onDecimal()
        digit(c, 5)
        c.onOperator('+')
        digit(c, 0)
        c.onDecimal()
        digit(c, 5)
        c.onEquals()
        assertEquals(2.0, c.saveState().accumulator, EPS)
    }

    @Test
    fun saveAndRestoreState() {
        val c = SimpleCalculator()
        digit(c, 7)
        c.onOperator('+')
        digit(c, 3)
        val snap = c.saveState()
        val c2 = SimpleCalculator()
        c2.restoreState(snap)
        assertEquals("3", c2.displayText())
        c2.onEquals()
        assertEquals(10.0, c2.saveState().accumulator, EPS)
    }

    @Test
    fun newDigitAfterResultStartsFresh() {
        val c = SimpleCalculator()
        digit(c, 5)
        c.onOperator('+')
        digit(c, 3)
        c.onEquals()
        assertEquals("8", c.displayText())
        digit(c, 2)
        assertEquals("2", c.displayText())
    }

    private fun digit(c: SimpleCalculator, d: Int) {
        c.onDigit(d)
    }

    companion object {
        private const val EPS = 1e-12
    }
}
