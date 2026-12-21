package com.dedseec.ddm

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.dedseec.ddm.engine.Disguise
import com.dedseec.ddm.engine.VaultLock
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The disguise: a normal, working calculator. Typing the vault PIN followed by "=" opens DDM.
 * Any other input is just calculated, so it looks and behaves like any calculator app.
 */
class CalculatorActivity : ComponentActivity() {
    private var expr by mutableStateOf("")
    private var result by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF101418)).systemBarsPadding(), contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(16.dp)) {
                    Text(
                        expr.ifEmpty { "0" }, color = Color.White, fontSize = 44.sp, textAlign = TextAlign.End,
                        maxLines = 2, modifier = Modifier.fillMaxWidth(),
                    )
                    Text(result, color = Color(0xFF9AA3B2), fontSize = 24.sp, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().height(36.dp))
                    Spacer(Modifier.height(16.dp))
                    val rows = listOf(
                        listOf("C", "⌫", "%", "÷"),
                        listOf("7", "8", "9", "×"),
                        listOf("4", "5", "6", "−"),
                        listOf("1", "2", "3", "+"),
                        listOf("00", "0", ".", "="),
                    )
                    rows.forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { k -> Key(k, Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Key(k: String, modifier: Modifier) {
        val op = k in setOf("÷", "×", "−", "+", "=")
        val fn = k in setOf("C", "⌫", "%")
        Box(
            modifier.aspectRatio(1f).clip(CircleShape)
                .background(if (op) Color(0xFF3D5AFE) else if (fn) Color(0xFF2A3038) else Color(0xFF1C2128))
                .clickable { press(k) },
            contentAlignment = Alignment.Center,
        ) {
            Text(k, color = Color.White, fontSize = 26.sp, fontWeight = if (op) FontWeight.Bold else FontWeight.Normal)
        }
    }

    private fun press(k: String) {
        when (k) {
            "C" -> { expr = ""; result = "" }
            "⌫" -> expr = expr.dropLast(1)
            "=" -> equals()
            else -> if (expr.length < 40) {
                val last = expr.lastOrNull()
                val isOp = k in setOf("÷", "×", "−", "+", "%")
                expr = if (isOp && last != null && last.toString() in setOf("÷", "×", "−", "+")) expr.dropLast(1) + k else expr + k
                result = runCatching { eval(expr) }.getOrDefault("")
            }
        }
    }

    private fun equals() {
        val typed = expr
        // Only digits: could be the secret code. Checked off the main thread; wrong codes are just numbers.
        if (typed.all { it.isDigit() } && VaultLock.isValidPin(typed) && Disguise.isOn(this) && VaultLock.hasPin(this)) {
            lifecycleScope.launch {
                if (VaultLock.check(this@CalculatorActivity, typed, silent = true) == VaultLock.Result.REAL) {
                    expr = ""
                    result = ""
                    startActivity(Intent(this@CalculatorActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                } else {
                    expr = typed
                    result = ""
                }
            }
            return
        }
        val r = runCatching { eval(typed) }.getOrNull()
        if (r != null && r.isNotEmpty()) {
            expr = r
            result = ""
        } else if (typed.isNotEmpty()) {
            result = "Error"
        }
    }

    // ---- tiny expression evaluator: + − × ÷ % with precedence ----

    private fun eval(s: String): String {
        if (s.isBlank()) return ""
        val p = Parser(s)
        val v = p.expr()
        if (!p.done()) throw IllegalArgumentException()
        return v.round(MathContext(12, RoundingMode.HALF_UP)).stripTrailingZeros().let {
            if (it.abs() < BigDecimal("1e12") && it.scale() <= 10) it.toPlainString() else it.toString()
        }
    }

    private class Parser(private val s: String) {
        private var i = 0
        fun done() = i >= s.length

        fun expr(): BigDecimal {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '−')) {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v.add(r) else v.subtract(r)
            }
            return v
        }

        private fun term(): BigDecimal {
            var v = factor()
            while (i < s.length && (s[i] == '×' || s[i] == '÷' || s[i] == '%')) {
                val op = s[i++]
                if (op == '%' && (i >= s.length || s[i] in "+−×÷")) {
                    v = v.divide(BigDecimal(100), MathContext.DECIMAL64)
                    continue
                }
                val r = factor()
                v = when (op) {
                    '×' -> v.multiply(r)
                    '÷' -> v.divide(r, MathContext.DECIMAL64)
                    else -> v.remainder(r)
                }
            }
            return v
        }

        private fun factor(): BigDecimal {
            if (i < s.length && s[i] == '−') {
                i++
                return factor().negate()
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i) throw IllegalArgumentException()
            return BigDecimal(s.substring(start, i))
        }
    }
}
