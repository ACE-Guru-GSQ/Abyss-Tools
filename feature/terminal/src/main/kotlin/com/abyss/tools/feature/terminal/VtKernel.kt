package com.abyss.tools.feature.terminal

/**
 * N-TERM-001 VT/ANSI 伪终端渲染内核 —— 纯 Kotlin、零 Android 依赖、可单测。
 *
 * 分层（FR-003）：[VtParser]（序列解析状态机）驱动 [VtScreen]（单元格矩阵）；
 * 渲染层只消费 [VtScreen.snapshot] 的结构化矩阵（或经 [VtRow.spans] 合并后的
 * 同式样文本段），绝不接触原始字节流。
 *
 * 支持面（FR-001）：
 *  - SGR：0 重置 / 1 粗体 / 22 取消粗体 / 30-37、90-97 前景 / 40-47、100-107
 *    背景 / 39、49 默认色 / 38;5;N 与 48;5;N 256 色 / 38;2;R;G;B 真彩
 *    （最近 256 色板映射，确定性可单测）；
 *  - 光标：CUU(A) / CUD(B) / CUF(C) / CUB(D) / CNL(E) / CPL(F) / CHA(G) /
 *    CUP(H、f) / VPA(d)；
 *  - 擦除：ED(J 0/1/2) / EL(K 0/1/2) / ECH(X)；
 *  - 滚动：DECSTBM(r) 滚动区 + 区内 LF 上滚 / ESC M 下滚（RI）；
 *  - 基元：BS / TAB（8 列硬停） / LF / CR / BEL（吞掉不响铃）；
 *  - ESC 7/8（DECSC/DECRC 存取光标）与 CSI s/u 同语义；
 *  - 自适应换行（隐式 DECAWM：列尾写入前换行）。
 *
 * 不支持的序列安全忽略（FR-002）：未识别 final 字节、DECSET/DECRST（?25h/l
 * 等私有开关）、DSR/DA（不回包 —— 本内核是渲染汇，不是交互终端）、OSC 窗口
 * 标题与 DCS/PM/APC/SOS 字符串型序列（整段吞到 ST/BEL）、字符集选择
 * （ESC ( X 吞一字）。吞 = 状态机回到 GROUND，不打印乱码、不抛异常。
 * CSI 数值参数与真彩色分量一律按上限夹取（FR-002：坏输入不溢出、不抛异常）。
 *
 * FR-005：滚出滚动区的行进滚回（有界 [VtScreen.maxScrollback]），超限淘汰
 * 最旧并计数（[VtScreen.evictedRows] 如实可查 —— 上屏时如实标注已淘汰行数）。
 */

// ── 样式与单元格（结构化矩阵的最小单元）──────────────────────────────

/** 单元格样式：粗体 + 256 色板索引（null = 终端默认前/背景）。 */
data class VtStyle(
    val bold: Boolean = false,
    val fg: Int? = null,
    val bg: Int? = null,
) {
    companion object {
        val DEFAULT = VtStyle()
    }
}

/** 单元格：字符 + 样式。 */
data class VtCell(val char: Char = ' ', val style: VtStyle = VtStyle.DEFAULT)

/** 同式样连续文本段（渲染层消费单元：文本 + 样式）。 */
data class VtSpan(val text: String, val style: VtStyle)

/** 一行（结构化）：单元格定长向量。 */
data class VtRow(val cells: List<VtCell>) {

    /** 合并同式样相邻单元格 → 渲染段（行尾默认空格裁剪）。 */
    fun spans(): List<VtSpan> {
        val trimmed = cells.dropLastWhile { it.char == ' ' && it.style == VtStyle.DEFAULT }
        if (trimmed.isEmpty()) return emptyList()
        val out = mutableListOf<VtSpan>()
        val sb = StringBuilder()
        var current: VtStyle = trimmed.first().style
        trimmed.forEach { cell ->
            if (cell.style != current) {
                out += VtSpan(sb.toString(), current)
                sb.clear()
                current = cell.style
            }
            sb.append(cell.char)
        }
        out += VtSpan(sb.toString(), current)
        return out
    }

    /** 纯文本视图（测试断言 / 无式样消费方）。 */
    fun text(): String = cells.joinToString("") { it.char.toString() }.dropLastWhile { it == ' ' }
}

// ── 屏幕（矩阵 + 光标 + 滚动区 + 滚回）──────────────────────────────

/**
 * VT 屏幕模型。坐标系：内部 0 基；DECSTBM 参数按 VT 惯例 1 基解析。
 * 光标 clamp 语义：光标移动永远夹在全屏范围内；换行滚动只发生在滚动区内。
 */
class VtScreen(
    val cols: Int = 80,
    val rows: Int = 24,
    val maxScrollback: Int = 200,
) {
    init {
        require(cols > 0 && rows > 0) { "screen must be positive: $cols x $rows" }
        require(maxScrollback >= 0) { "maxScrollback must be >= 0 (was $maxScrollback)" }
    }

    private var grid: Array<Array<VtCell>> = Array(rows) { Array(cols) { VtCell() } }

    /** 光标（0 基，只读扇出给解析器分派用）。 */
    var cursorRow: Int = 0
        private set
    var cursorCol: Int = 0
        private set

    /** 滚动区（0 基闭区间；DECSTBM 解析后存这里，默认全屏）。 */
    private var scrollTop = 0
    private var scrollBottom = rows - 1

    /** 滚出滚动区的行（有界滚回，FR-005）。 */
    private val scrollback = ArrayDeque<List<VtCell>>()

    /** 超过滚回上限被淘汰的行数（如实计数，UI 标注用）。 */
    var evictedRows: Int = 0
        private set

    /** 保存的光标（DECSC/DECRC 与 CSI s/u 共用）。 */
    private var savedRow = 0
    private var savedCol = 0

    // ── 基元 ─────────────────────────────────────────────────────────

    fun putChar(char: Char, style: VtStyle) {
        if (cursorCol >= cols) {
            newline()
            cursorCol = 0
        }
        grid[cursorRow][cursorCol] = VtCell(char, style)
        cursorCol++
    }

    fun carriageReturn() {
        cursorCol = 0
    }

    /** LF / IND / NEL 的换行体：区内底行 → 区内上滚一行；否则光标下移（夹屏）。 */
    fun newline() {
        if (cursorRow == scrollBottom) scrollUp()
        else cursorRow = (cursorRow + 1).coerceAtMost(rows - 1)
    }

    /** RI（ESC M）：区内顶行 → 区内下滚；否则光标上移（夹屏）。 */
    fun reverseNewline() {
        if (cursorRow == scrollTop) scrollDown()
        else cursorRow = (cursorRow - 1).coerceAtLeast(0)
    }

    fun backspace() {
        cursorCol = (cursorCol - 1).coerceAtLeast(0)
    }

    /** TAB：下一硬停（8 列）；行尾停最后一列。 */
    fun tab() {
        cursorCol = ((cursorCol / TAB_WIDTH + 1) * TAB_WIDTH).coerceAtMost(cols - 1)
    }

    // ── 光标移动（全部夹屏；参数 0 按 1 处理 —— VT 惯例）────────────

    fun moveCursor(deltaRow: Int, deltaCol: Int) {
        cursorRow = (cursorRow + deltaRow).coerceIn(0, rows - 1)
        cursorCol = (cursorCol + deltaCol).coerceIn(0, cols - 1)
    }

    fun positionCursor(row1: Int, col1: Int) {
        cursorRow = (row1 - 1).coerceIn(0, rows - 1)
        cursorCol = (col1 - 1).coerceIn(0, cols - 1)
    }

    fun saveCursor() {
        savedRow = cursorRow
        savedCol = cursorCol
    }

    fun restoreCursor() {
        cursorRow = savedRow
        cursorCol = savedCol
    }

    // ── 擦除 ─────────────────────────────────────────────────────────

    /** ED：mode 0=光标到屏尾 / 1=屏首到光标 / 2=全屏（光标不动）。 */
    fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseLine(0)
                for (r in cursorRow + 1 until rows) blankRow(r)
            }
            1 -> {
                eraseLine(1)
                for (r in 0 until cursorRow) blankRow(r)
            }
            2 -> for (r in 0 until rows) blankRow(r)
        }
    }

    /** EL：mode 0=光标到行尾 / 1=行首到光标 / 2=整行（光标不动）。 */
    fun eraseLine(mode: Int) {
        when (mode) {
            0 -> for (c in cursorCol until cols) grid[cursorRow][c] = VtCell()
            1 -> for (c in 0..cursorCol) grid[cursorRow][c] = VtCell()
            2 -> blankRow(cursorRow)
        }
    }

    /** ECH：从光标起 n 格置空（n=0 按 1 —— VT 惯例）。 */
    fun eraseChars(count: Int) {
        val n = count.coerceAtLeast(1)
        for (c in cursorCol until (cursorCol + n).coerceAtMost(cols)) {
            grid[cursorRow][c] = VtCell()
        }
    }

    // ── 滚动区 ───────────────────────────────────────────────────────

    /**
     * DECSTBM（1 基闭区间）：top < bottom 且都在屏内才接受；非法参数安全
     * 忽略（FR-002）。设置成功时光标回原点（0,0）—— DECSTBM 官方语义。
     */
    fun setScrollRegion(top1: Int, bottom1: Int) {
        val top = top1.coerceAtLeast(1)
        val bottom = bottom1.coerceAtMost(rows)
        if (top >= bottom) return
        scrollTop = top - 1
        scrollBottom = bottom - 1
        positionCursor(1, 1)
    }

    /** 区内上滚一行（LF 触发）：顶行进滚回，区尾补空行。 */
    fun scrollUp() {
        scrollbackOut(grid[scrollTop].toList())
        for (r in scrollTop until scrollBottom) grid[r] = grid[r + 1]
        grid[scrollBottom] = Array(cols) { VtCell() }
    }

    /** 区内下滚一行（RI 触发）：区尾行丢弃，区顶补空行。 */
    fun scrollDown() {
        for (r in scrollBottom downTo scrollTop + 1) grid[r] = grid[r - 1]
        grid[scrollTop] = Array(cols) { VtCell() }
    }

    // ── 快照 ─────────────────────────────────────────────────────────

    /** 滚回行（淘汰计数 [evictedRows] 由 UI 另行标注）。 */
    fun scrollbackRows(): List<VtRow> = scrollback.map { VtRow(it) }

    /** 当前屏幕矩阵（滚回之后，直接消费区）。 */
    fun snapshot(): List<VtRow> = grid.map { VtRow(it.toList()) }

    private fun scrollbackOut(row: List<VtCell>) {
        scrollback.addLast(row)
        while (scrollback.size > maxScrollback) {
            scrollback.removeFirst()
            evictedRows++
        }
    }

    private fun blankRow(r: Int) {
        grid[r] = Array(cols) { VtCell() }
    }

    private companion object {
        const val TAB_WIDTH = 8
    }
}

// ── 解析器（状态机）──────────────────────────────────────────────────

/** 解析状态（经典 VT 状态机的本仓子集）。 */
private enum class ParseState { GROUND, ESCAPE, CSI, STRING, STRING_ESC, CHARSET }

/**
 * VT 解析器：feed 任意字符串（UTF-8 已解码后的字符流），驱动 [screen]。
 * 全程无异常路径 —— 任何未识别序列回到 GROUND 并丢弃（FR-002）。
 */
class VtParser(private val screen: VtScreen) {

    private var state = ParseState.GROUND
    private var runningStyle = VtStyle.DEFAULT

    /** CSI 参数表（分号分段；数字累积，分号为界）。 */
    private var params = mutableListOf<Int>()
    private var currentNumber = -1
    private var privateMarker: Char? = null

    /** 批量喂入。 */
    fun feed(text: String) {
        text.forEach(::feedChar)
    }

    private fun feedChar(ch: Char) {
        when (state) {
            ParseState.GROUND -> ground(ch)
            ParseState.ESCAPE -> escape(ch)
            ParseState.CSI -> csi(ch)
            ParseState.STRING -> when (ch) {
                '\u001B' -> state = ParseState.STRING_ESC
                '\u0007' -> state = ParseState.GROUND // BEL 结束字符串型序列
                else -> Unit // OSC 标题 / DCS / PM / APC / SOS 内容：整段吞掉不渲染
            }
            ParseState.STRING_ESC -> when (ch) {
                '\\' -> state = ParseState.GROUND // ST（ESC \）结束
                else -> state = ParseState.GROUND // 非 ST：安全结束（保守）
            }
            ParseState.CHARSET -> state = ParseState.GROUND // 吞一个字符集指示符
        }
    }

    private fun ground(ch: Char) {
        when (ch) {
            ' ' -> screen.putChar(' ', runningStyle)
            '\n' -> screen.newline()
            '\r' -> screen.carriageReturn()
            '\t' -> screen.tab()
            '\b' -> screen.backspace()
            '\u0007' -> Unit // BEL：吞掉不响铃
            '\u001B' -> state = ParseState.ESCAPE
            else -> {
                if (ch.code in 0x20..0x7E || ch.code >= 0xA0) {
                    screen.putChar(ch, runningStyle)
                }
                // 其余 C0 控制符：安全吞掉（FR-002）
            }
        }
    }

    private fun escape(ch: Char) {
        when (ch) {
            '[' -> {
                state = ParseState.CSI
                params = mutableListOf()
                currentNumber = -1
                privateMarker = null
            }
            ']' -> state = ParseState.STRING // OSC
            'P', 'X', '^', '_' -> state = ParseState.STRING // DCS / SOS / PM / APC
            '(', ')', '*', '+' -> state = ParseState.CHARSET
            '7' -> {
                screen.saveCursor()
                state = ParseState.GROUND
            }
            '8' -> {
                screen.restoreCursor()
                state = ParseState.GROUND
            }
            'M' -> {
                screen.reverseNewline()
                state = ParseState.GROUND
            }
            'D' -> {
                screen.newline()
                state = ParseState.GROUND
            }
            'E' -> {
                screen.newline()
                screen.carriageReturn()
                state = ParseState.GROUND
            }
            'c' -> {
                // RIS 全复位：式样清零 + 滚动区复位 + 光标原点 + 全屏清
                runningStyle = VtStyle.DEFAULT
                screen.setScrollRegion(1, screen.rows)
                screen.eraseDisplay(2)
                screen.positionCursor(1, 1)
                state = ParseState.GROUND
            }
            '\\' -> state = ParseState.GROUND // 孤立 ST：吞
            else -> state = ParseState.GROUND // 未识别 ESC final：安全忽略
        }
    }

    private fun csi(ch: Char) {
        when {
            ch in '0'..'9' -> {
                val digit = ch - '0'
                // 参数累加夹在上限内：超长数字串（ESC[99999999999999C）不溢出成负数
                currentNumber = if (currentNumber < 0) digit
                else (currentNumber * 10 + digit).coerceAtMost(MAX_PARAM)
            }
            ch == ';' -> {
                params.add(currentNumber.takeIf { it >= 0 } ?: 0)
                currentNumber = -1
            }
            ch == '?' -> privateMarker = '?'
            ch.code in 0x40..0x7E -> {
                params.add(currentNumber.takeIf { it >= 0 } ?: 0)
                dispatch(ch)
                state = ParseState.GROUND
            }
            else -> {
                // 参数区间中间字节（空格 / 等号 / 小于号）：吞掉继续等 final
            }
        }
    }

    /** final 字节分派（参数缺省 0；VT 惯例 0 按 1 处理）。 */
    private fun dispatch(final: Char) {
        if (privateMarker != null) {
            // DECSET/DECRST 等私有序列：安全忽略（FR-002）
            return
        }
        val p = { index: Int -> (params.getOrElse(index) { 0 }) }
        val p1 = { p(0).coerceAtLeast(1) }
        when (final) {
            'A' -> screen.moveCursor(-p1(), 0)
            'B' -> screen.moveCursor(p1(), 0)
            'C' -> screen.moveCursor(0, p1())
            'D' -> screen.moveCursor(0, -p1())
            'E' -> {
                screen.moveCursor(p1(), 0)
                screen.carriageReturn()
            }
            'F' -> {
                screen.moveCursor(-p1(), 0)
                screen.carriageReturn()
            }
            'G' -> screen.positionCursor(screen.cursorRow + 1, p1())
            'H', 'f' -> screen.positionCursor(p(0).coerceAtLeast(1), p(1).coerceAtLeast(1))
            'd' -> screen.positionCursor(p1(), screen.cursorCol + 1)
            'J' -> screen.eraseDisplay(p(0))
            'K' -> screen.eraseLine(p(0))
            'X' -> screen.eraseChars(p(0))
            'r' -> screen.setScrollRegion(p(0).coerceAtLeast(1), p(1).takeIf { it > 0 } ?: screen.rows)
            's' -> screen.saveCursor()
            'u' -> screen.restoreCursor()
            'm' -> applySgr()
            else -> Unit // 未识别 final：安全忽略（FR-002）
        }
    }

    /**
     * SGR：式样状态机（38/48 的子参数形态在参数表内就地消费）。
     *
     * 组合序列正确性（缺陷收口）：38/48 分支由 [applyExtendedColor] 直接把游标
     * 推进到「下一个待处理参数」，故此处对该两分支 `continue` 跳过统一的 i++，
     * 否则组合序列（如 `38;5;196;31`）会多跳一位、把紧随其后的参数吞掉。
     */
    private fun applySgr() {
        var i = 0
        while (i < params.size) {
            when (val code = params[i]) {
                0 -> runningStyle = VtStyle.DEFAULT
                1 -> runningStyle = runningStyle.copy(bold = true)
                2, 3, 4, 5, 6, 7, 8, 9 -> Unit // dim/italic/underline/blink…：安全忽略
                21, 22 -> runningStyle = runningStyle.copy(bold = false)
                24, 25, 27, 29 -> Unit
                in 30..37 -> runningStyle = runningStyle.copy(fg = code - 30)
                38 -> {
                    i = applyExtendedColor(i, isForeground = true)
                    continue
                }
                39 -> runningStyle = runningStyle.copy(fg = null)
                in 40..47 -> runningStyle = runningStyle.copy(bg = code - 40)
                48 -> {
                    i = applyExtendedColor(i, isForeground = false)
                    continue
                }
                49 -> runningStyle = runningStyle.copy(bg = null)
                in 90..97 -> runningStyle = runningStyle.copy(fg = code - 90 + 8)
                in 100..107 -> runningStyle = runningStyle.copy(bg = code - 100 + 8)
                else -> Unit
            }
            i++
        }
    }

    /**
     * 38;5;N / 48;5;N 与 38;2;R;G;B 的子参数消费。返回「下一个参数下标」
     * （5 子形态吃 2 个后续参数、2 子形态吃 3 个）。
     */
    private fun applyExtendedColor(at: Int, isForeground: Boolean): Int {
        return when (params.getOrNull(at + 1)) {
            5 -> {
                val n = params.getOrNull(at + 2)?.coerceIn(0, 255)
                if (n != null) {
                    runningStyle = if (isForeground) runningStyle.copy(fg = n) else runningStyle.copy(bg = n)
                }
                at + 3
            }
            2 -> {
                val r = params.getOrNull(at + 2) ?: return at + 5
                val g = params.getOrNull(at + 3) ?: return at + 5
                val b = params.getOrNull(at + 4) ?: return at + 5
                val mapped = VtPalette.nearest(r, g, b)
                runningStyle = if (isForeground) runningStyle.copy(fg = mapped) else runningStyle.copy(bg = mapped)
                at + 5
            }
            else -> at + 2 // 形态残缺：吞掉模式参数，安全忽略
        }
    }

    private companion object {
        /** CSI 数值参数上限（VT 惯例 16 位）；超限一律夹取，防溢出致语义漂移。 */
        const val MAX_PARAM = 65535
    }
}

// ── 256 色板与真彩最近映射（确定性）──────────────────────────────────

/** xterm-256 色板：0-15 基本色 / 16-231 6×6×6 立方 / 232-255 灰阶。 */
object VtPalette {

    private val BASIC = arrayOf(
        intArrayOf(0, 0, 0), intArrayOf(128, 0, 0), intArrayOf(0, 128, 0), intArrayOf(128, 128, 0),
        intArrayOf(0, 0, 128), intArrayOf(128, 0, 128), intArrayOf(0, 128, 128), intArrayOf(192, 192, 192),
        intArrayOf(128, 128, 128), intArrayOf(255, 0, 0), intArrayOf(0, 255, 0), intArrayOf(255, 255, 0),
        intArrayOf(0, 0, 255), intArrayOf(255, 0, 255), intArrayOf(0, 255, 255), intArrayOf(255, 255, 255),
    )

    private val CUBE_STEPS = intArrayOf(0, 95, 135, 175, 215, 255)

    /** 色板真值（0..255 序号 → RGB 三元组，只读）。 */
    fun rgb(index: Int): IntArray {
        require(index in 0..255) { "palette index out of range: $index" }
        return when (index) {
            in 0..15 -> BASIC[index]
            in 16..231 -> {
                val n = index - 16
                intArrayOf(CUBE_STEPS[(n / 36) % 6], CUBE_STEPS[(n / 6) % 6], CUBE_STEPS[n % 6])
            }
            else -> {
                val g = (index - 232) * 10 + 8
                intArrayOf(g, g, g)
            }
        }
    }

    /**
     * 真彩 → 最近色板序号（欧氏距离；平局取小 —— 确定性保证单测稳定）。
     *
     * 分量先按 8 位通道语义夹取到 0..255：越界分量（如 `38;2;1000000;0;0`）
     * 等同按 255 处理 —— 既不会产生负数距离、也不在平方时溢出（缺陷收口）。
     * 距离以 Long 累计，对任意 Int 入参都不溢出。
     */
    fun nearest(r: Int, g: Int, b: Int): Int {
        val rr = r.coerceIn(0, 255)
        val gg = g.coerceIn(0, 255)
        val bb = b.coerceIn(0, 255)
        var bestIndex = 0
        var bestDistance = Long.MAX_VALUE
        for (index in 0..255) {
            val rgb = rgb(index)
            val d = squared(rgb[0], rr) + squared(rgb[1], gg) + squared(rgb[2], bb)
            if (d < bestDistance) {
                bestDistance = d
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun squared(a: Int, b: Int): Long {
        val diff = (a - b).toLong()
        return diff * diff
    }
}
