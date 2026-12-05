package com.virtualtouch.studio.mini

class MiniError(msg: String) : RuntimeException(msg)
class ReturnEx(val v: Any?) : RuntimeException(null, null, false, false)
class BreakEx : RuntimeException(null, null, false, false)
class StopEx : RuntimeException(null, null, false, false)

object MiniNo

interface MiniHost {
    fun print(s: String)
    fun addText(s: String)
    fun addButton(label: String, fn: Fn)
    fun clearUi()
    fun device(name: String, args: List<Any?>): Any?
}

class Env(val parent: Env?) {
    val vars = HashMap<String, Any?>()
    fun find(n: String): Env? {
        var e: Env? = this
        while (e != null) { if (e.vars.containsKey(n)) return e; e = e.parent }
        return null
    }
    fun get(n: String): Any? = (find(n) ?: throw MiniError("Unknown name '$n'")).vars[n]
    fun set(n: String, v: Any?) { (find(n) ?: throw MiniError("Unknown name '$n'")).vars[n] = v }
    fun def(n: String, v: Any?) { vars[n] = v }
}

typealias Ex = (Env) -> Any?

class Fn(val params: List<String>, val body: Ex, val closure: Env)

data class Tok(val k: Char, val s: String, val line: Int) // n num, s string, i ident, o operator, e eof

private val TWO = setOf("==", "!=", "<=", ">=", "&&", "||", "+=", "-=", "*=", "/=", "..", "->")

fun lex(src: String): List<Tok> {
    val out = ArrayList<Tok>()
    var i = 0
    var line = 1
    val n = src.length
    while (i < n) {
        val c = src[i]
        when {
            c == '\n' -> { line++; i++ }
            c.isWhitespace() -> i++
            c == '/' && i + 1 < n && src[i + 1] == '/' -> { while (i < n && src[i] != '\n') i++ }
            c.isDigit() -> {
                val st = i
                while (i < n && (src[i].isDigit() || (src[i] == '.' && i + 1 < n && src[i + 1].isDigit()))) i++
                out += Tok('n', src.substring(st, i), line)
            }
            c.isLetter() || c == '_' -> {
                val st = i
                while (i < n && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                out += Tok('i', src.substring(st, i), line)
            }
            c == '"' -> {
                i++
                val sb = StringBuilder()
                var depth = 0
                while (i < n && !(src[i] == '"' && depth == 0)) {
                    val ch = src[i]
                    if (ch == '\\' && i + 1 < n) {
                        i++
                        sb.append(when (src[i]) { 'n' -> '\n'; 't' -> '\t'; else -> src[i] })
                        i++
                        continue
                    }
                    if (ch == '\n') line++
                    if (ch == '$' && i + 1 < n && src[i + 1] == '{') depth++
                    else if (ch == '}' && depth > 0) depth--
                    sb.append(ch)
                    i++
                }
                if (i >= n) throw MiniError("Line $line: unterminated string")
                i++
                out += Tok('s', sb.toString(), line)
            }
            else -> {
                val two = if (i + 1 < n) src.substring(i, i + 2) else ""
                if (two in TWO) { out += Tok('o', two, line); i += 2 } else { out += Tok('o', c.toString(), line); i++ }
            }
        }
    }
    out += Tok('e', "", line)
    return out
}

fun fmt(v: Any?): String = when (v) {
    null -> "null"
    is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
    is List<*> -> v.joinToString(", ", "[", "]") { fmt(it) }
    else -> v.toString()
}

fun truthy(v: Any?): Boolean = when (v) { null -> false; is Boolean -> v; is Double -> v != 0.0; else -> true }

fun num(v: Any?): Double = when (v) {
    is Double -> v
    is Boolean -> if (v) 1.0 else 0.0
    is String -> v.toDoubleOrNull() ?: throw MiniError("'$v' is not a number")
    else -> throw MiniError("Expected a number but got ${fmt(v)}")
}

class Interp(val host: MiniHost, val halt: () -> Boolean) {

    fun tick() { if (halt() || Thread.currentThread().isInterrupted) throw StopEx() }

    fun sleepMs(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            tick()
            val left = end - System.currentTimeMillis()
            if (left <= 0) return
            try { Thread.sleep(minOf(left, 50L)) } catch (_: InterruptedException) { throw StopEx() }
        }
    }

    fun run(src: String) {
        val prog = Parser(lex(src), this).program()
        prog(Env(null))
    }

    fun callFn(f: Fn, a: List<Any?>): Any? {
        tick()
        val e = Env(f.closure)
        if (f.params.isEmpty()) e.def("it", a.firstOrNull()) else f.params.forEachIndexed { i, n -> e.def(n, a.getOrNull(i)) }
        return try { f.body(e) } catch (r: ReturnEx) { r.v }
    }

    @Suppress("UNCHECKED_CAST")
    fun member(o: Any?, n: String, a: List<Any?>): Any? = when {
        o is List<*> && (n == "size" || n == "length") -> o.size.toDouble()
        o is List<*> && n == "add" -> { (o as MutableList<Any?>).add(a[0]); null }
        o is List<*> && n == "contains" -> o.contains(a[0])
        o is List<*> && n == "get" -> o.getOrNull(num(a[0]).toInt())
        o is List<*> && n == "clear" -> { (o as MutableList<Any?>).clear(); null }
        o is String && (n == "length" || n == "size") -> o.length.toDouble()
        o is String && n == "uppercase" -> o.uppercase()
        o is String && n == "lowercase" -> o.lowercase()
        o is String && n == "contains" -> o.contains(fmt(a[0]), true)
        o is String && n == "trim" -> o.trim()
        o is Double && n == "toInt" -> Math.floor(o)
        o is Fn && n == "invoke" -> callFn(o, a)
        else -> throw MiniError("Unknown member '$n'")
    }

    fun builtin(n: String, a: List<Any?>): Any? = when (n) {
        "println", "log", "print" -> { host.print(a.joinToString(" ") { fmt(it) }); null }
        "text", "label" -> host.addText(fmt(a.getOrNull(0)))
        "button" -> host.addButton(fmt(a.getOrNull(0)), a.getOrNull(1) as? Fn ?: throw MiniError("button(\"name\") { ... } needs a block"))
        "clear" -> host.clearUi()
        "sleep", "delay", "wait" -> sleepMs(num(a.getOrNull(0)).toLong())
        "repeat" -> { val f = a.getOrNull(1) as? Fn ?: throw MiniError("repeat(n) { ... }"); for (i in 0 until num(a[0]).toInt()) callFn(f, listOf(i.toDouble())); null }
        "listOf", "mutableListOf" -> a.toMutableList()
        "random" -> if (a.size >= 2) num(a[0]) + kotlin.random.Random.nextDouble() * (num(a[1]) - num(a[0])) else kotlin.random.Random.nextDouble()
        "abs" -> Math.abs(num(a[0]))
        "min" -> minOf(num(a[0]), num(a[1]))
        "max" -> maxOf(num(a[0]), num(a[1]))
        "round" -> Math.round(num(a[0])).toDouble()
        "sqrt" -> Math.sqrt(num(a[0]))
        "now" -> System.currentTimeMillis().toDouble()
        "str" -> fmt(a.getOrNull(0))
        "toInt" -> Math.floor(num(a[0]))
        else -> {
            val r = host.device(n, a)
            if (r === MiniNo) throw MiniError("Unknown function '$n'")
            r
        }
    }
}

class Parser(private val t: List<Tok>, private val ip: Interp) {
    private var p = 0

    private fun err(m: String) = MiniError("Line ${t[p].line}: $m")
    private fun isOp(s: String) = t[p].k == 'o' && t[p].s == s
    private fun accept(s: String): Boolean {
        if ((t[p].k == 'o' || t[p].k == 'i') && t[p].s == s) { p++; return true }
        return false
    }
    private fun expect(s: String) { if (!accept(s)) throw err("Expected '$s' but found '${t[p].s}'") }
    private fun ident(): String { if (t[p].k != 'i') throw err("Expected a name but found '${t[p].s}'"); return t[p++].s }
    private fun seq(l: List<Ex>): Ex = { e -> var r: Any? = null; for (s in l) r = s(e); r }

    fun program(): Ex {
        val l = ArrayList<Ex>()
        while (t[p].k != 'e') l += stmt()
        return seq(l)
    }

    private fun stmts(): List<Ex> {
        expect("{")
        val l = ArrayList<Ex>()
        while (!isOp("}")) {
            if (t[p].k == 'e') throw err("Missing '}'")
            l += stmt()
        }
        expect("}")
        return l
    }

    private fun scoped(): Ex { val s = seq(stmts()); return { e -> s(Env(e)) } }
    private fun blockOrStmt(): Ex = if (isOp("{")) scoped() else stmt()
    private val noop: Ex = { _ -> null }

    private fun stmt(): Ex {
        while (accept(";")) { }
        if (isOp("}") || t[p].k == 'e') return noop
        val tk = t[p]
        if (tk.k == 'i') {
            when (tk.s) {
                "val", "var" -> {
                    p++
                    val n = ident()
                    if (accept(":")) ident()
                    expect("=")
                    val v = expr()
                    return { e -> e.def(n, v(e)); null }
                }
                "fun" -> {
                    p++
                    val n = ident()
                    expect("(")
                    val ps = ArrayList<String>()
                    while (!isOp(")")) { ps += ident(); if (accept(":")) ident(); accept(",") }
                    expect(")")
                    if (accept(":")) ident()
                    val body = seq(stmts())
                    return { e -> e.def(n, Fn(ps, body, e)); null }
                }
                "if" -> {
                    p++
                    expect("(")
                    val c = expr()
                    expect(")")
                    val a = blockOrStmt()
                    val b = if (accept("else")) blockOrStmt() else null
                    return { e -> if (truthy(c(e))) a(e) else b?.invoke(e) }
                }
                "while" -> {
                    p++
                    expect("(")
                    val c = expr()
                    expect(")")
                    val body = blockOrStmt()
                    return { e ->
                        while (truthy(c(e))) {
                            ip.tick()
                            try { body(e) } catch (_: BreakEx) { break }
                        }
                        null
                    }
                }
                "for" -> {
                    p++
                    expect("(")
                    val n = ident()
                    expect("in")
                    val a = expr()
                    val b = if (accept("..")) expr() else null
                    expect(")")
                    val body = blockOrStmt()
                    return { e ->
                        val items: Iterable<Any?> = if (b != null) {
                            val lo = num(a(e)).toLong(); val hi = num(b(e)).toLong()
                            (lo..hi).map { it.toDouble() }
                        } else (a(e) as? List<*>)?.toList() ?: throw MiniError("for needs a list or a range")
                        for (x in items) {
                            ip.tick()
                            val ie = Env(e)
                            ie.def(n, x)
                            try { body(ie) } catch (_: BreakEx) { break }
                        }
                        null
                    }
                }
                "return" -> {
                    p++
                    val v = if (isOp("}") || t[p].k == 'e') null else expr()
                    val r: Ex = { e -> throw ReturnEx(v?.invoke(e)) }
                    return r
                }
                "break" -> { p++; val r: Ex = { _ -> throw BreakEx() }; return r }
            }
            val nx = t[p + 1]
            if (nx.k == 'o' && nx.s in setOf("=", "+=", "-=", "*=", "/=")) {
                p += 2
                val n = tk.s
                val op = nx.s
                val v = expr()
                return { e ->
                    val nv = if (op == "=") v(e) else arith(op.dropLast(1), e.get(n), v(e))
                    e.set(n, nv)
                    null
                }
            }
        }
        return expr()
    }

    private fun arith(op: String, a: Any?, b: Any?): Any? = when (op) {
        "+" -> if (a is String || b is String || a is List<*>) fmt(a) + fmt(b) else num(a) + num(b)
        "-" -> num(a) - num(b)
        "*" -> num(a) * num(b)
        "/" -> { val d = num(b); if (d == 0.0) throw MiniError("Division by zero"); num(a) / d }
        "%" -> num(a) % num(b)
        else -> throw MiniError("Bad operator $op")
    }

    fun expr(): Ex = orE()

    private fun orE(): Ex {
        var l = andE()
        while (accept("||")) { val a = l; val r = andE(); l = { e -> truthy(a(e)) || truthy(r(e)) } }
        return l
    }

    private fun andE(): Ex {
        var l = eqE()
        while (accept("&&")) { val a = l; val r = eqE(); l = { e -> truthy(a(e)) && truthy(r(e)) } }
        return l
    }

    private fun eqE(): Ex {
        var l = cmpE()
        while (isOp("==") || isOp("!=")) {
            val neg = t[p++].s == "!="
            val a = l; val r = cmpE()
            l = { e -> (a(e) == r(e)) != neg }
        }
        return l
    }

    private fun cmpE(): Ex {
        var l = addE()
        while (isOp("<") || isOp(">") || isOp("<=") || isOp(">=")) {
            val op = t[p++].s
            val a = l; val r = addE()
            l = { e ->
                val x = a(e); val y = r(e)
                val c = if (x is String && y is String) x.compareTo(y).toDouble() else num(x) - num(y)
                when (op) { "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 }
            }
        }
        return l
    }

    private fun addE(): Ex {
        var l = mulE()
        while (isOp("+") || isOp("-")) {
            val op = t[p++].s
            val a = l; val r = mulE()
            l = { e -> arith(op, a(e), r(e)) }
        }
        return l
    }

    private fun mulE(): Ex {
        var l = unaryE()
        while (isOp("*") || isOp("/") || isOp("%")) {
            val op = t[p++].s
            val a = l; val r = unaryE()
            l = { e -> arith(op, a(e), r(e)) }
        }
        return l
    }

    private fun unaryE(): Ex {
        if (accept("!")) { val a = unaryE(); return { e -> !truthy(a(e)) } }
        if (accept("-")) { val a = unaryE(); return { e -> -num(a(e)) } }
        return postfix()
    }

    private fun args(): List<Ex> {
        val l = ArrayList<Ex>()
        while (!isOp(")")) {
            if (t[p].k == 'e') throw err("Missing ')'")
            l += if (isOp("{")) lambdaLit() else expr()
            accept(",")
        }
        expect(")")
        return l
    }

    private fun lambdaLit(): Ex {
        expect("{")
        val ps = ArrayList<String>()
        if (t[p].k == 'i' && t[p + 1].k == 'o' && (t[p + 1].s == "->" || t[p + 1].s == ",")) {
            while (!accept("->")) { ps += ident(); accept(",") }
        }
        val l = ArrayList<Ex>()
        while (!isOp("}")) {
            if (t[p].k == 'e') throw err("Missing '}'")
            l += stmt()
        }
        expect("}")
        val body = seq(l)
        return { e -> Fn(ps, body, e) }
    }

    private fun postfix(): Ex {
        var x = primary()
        while (true) {
            if (isOp("[")) {
                p++
                val i = expr()
                expect("]")
                val o = x
                x = { e -> (o(e) as? List<*>)?.getOrNull(num(i(e)).toInt()) }
            } else if (isOp(".")) {
                p++
                val n = ident()
                val a = if (accept("(")) args() else emptyList()
                val o = x
                x = { e -> ip.member(o(e), n, a.map { it(e) }) }
            } else break
        }
        return x
    }

    private fun primary(): Ex {
        val tk = t[p]
        when (tk.k) {
            'n' -> { p++; val v = tk.s.toDouble(); return { _ -> v } }
            's' -> { p++; return template(tk.s) }
            'o' -> {
                if (tk.s == "(") {
                    p++
                    val v = expr()
                    expect(")")
                    return v
                }
                if (tk.s == "{") return lambdaLit()
            }
            'i' -> {
                p++
                when (tk.s) {
                    "true" -> return { _ -> true }
                    "false" -> return { _ -> false }
                    "null" -> return { _ -> null }
                }
                val name = tk.s
                if (isOp("(")) {
                    p++
                    val a = ArrayList(args())
                    if (isOp("{")) a += lambdaLit()
                    return { e ->
                        val vals = a.map { it(e) }
                        val f = e.find(name)?.vars?.get(name)
                        if (f is Fn) ip.callFn(f, vals) else ip.builtin(name, vals)
                    }
                }
                if (isOp("{") && (name == "button" || name == "repeat")) {
                    val lam = lambdaLit()
                    return { e -> ip.builtin(name, listOf(lam(e))) }
                }
                return { e -> e.get(name) }
            }
        }
        throw err("Unexpected '${tk.s}'")
    }

    private fun template(s: String): Ex {
        if (!s.contains('$')) return { _ -> s }
        val parts = ArrayList<Any>()
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '$' && i + 1 < s.length && s[i + 1] == '{') {
                var d = 1
                var j = i + 2
                while (j < s.length && d > 0) { if (s[j] == '{') d++ else if (s[j] == '}') d--; j++ }
                if (sb.isNotEmpty()) { parts += sb.toString(); sb.clear() }
                parts += Parser(lex(s.substring(i + 2, j - 1)), ip).expr()
                i = j
            } else if (c == '$' && i + 1 < s.length && (s[i + 1].isLetter() || s[i + 1] == '_')) {
                var j = i + 1
                while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                val name = s.substring(i + 1, j)
                if (sb.isNotEmpty()) { parts += sb.toString(); sb.clear() }
                val ex: Ex = { e -> e.get(name) }
                parts += ex
                i = j
            } else { sb.append(c); i++ }
        }
        if (sb.isNotEmpty()) parts += sb.toString()
        return { e ->
            val out = StringBuilder()
            for (x in parts) {
                @Suppress("UNCHECKED_CAST")
                if (x is String) out.append(x) else out.append(fmt((x as Ex)(e)))
            }
            out.toString()
        }
    }
}

object MiniCheck {
    private val dummy = object : MiniHost {
        override fun print(s: String) {}
        override fun addText(s: String) {}
        override fun addButton(label: String, fn: Fn) {}
        override fun clearUi() {}
        override fun device(name: String, args: List<Any?>): Any? = MiniNo
    }

    fun check(code: String): String? = try {
        Parser(lex(code), Interp(dummy) { false }).program()
        null
    } catch (e: MiniError) { e.message } catch (e: Exception) { e.message ?: "Syntax error" }
}
