package com.abyss.tools.plugin.api

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * N-LANG-002 FR-005：plugin-api Java 契约的 ABI 快照比对。
 *
 * <p>为什么要这个测试：插件 DEX 由 `DexClassLoader` 加载，插件方按 [abi/plugin-api.txt]
 * 里的签名编译。宿主若悄悄改方法名 / 参数 / 返回类型，编译期毫无感觉，运行时才
 * `NoSuchMethodError` —— 而那时用户手机上已经装了旧插件。本测试把「破坏性变更」
 * 变成 `./gradlew test` 里的一行断言。
 *
 * <p>有意变更流程：先提升 [PluginContract.HOST_API_VERSION]（FR-002，只增不减），
 * 再同步 `abi/plugin-api.txt`，快照 diff 随 PR 被审。
 *
 * <p>口径：只扫 `src/main/java/**/*.java`；`type / ctor / method / field` 四类行，
 * 与文件顺序、注释、空行无关；泛型擦除，JDK 常见类型落全限定名（String →
 * java.lang.String），避免「同一签名两种写法」造成假漂移。
 */
class PluginAbiSnapshotTest {

    @Test
    fun `abi snapshot matches java contract`() {
        val module = moduleDir()
        val srcRoot = File(module, "src/main/java")
        val snapshotFile = File(module, "abi/plugin-api.txt")
        assertTrue("缺少 ABI 快照：${snapshotFile.path}", snapshotFile.isFile)

        val sources = srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .sortedBy { it.path }
            .toList()
        assertTrue("契约层没有任何 .java 源文件 —— 空快照不算通过", sources.isNotEmpty())

        val actual = sources.flatMap { parseJava(it) }.toSet()
        val expected = snapshotFile.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

        val missing = (expected - actual).sorted()
        val added = (actual - expected).sorted()
        val message = buildString {
            appendLine("ABI 漂移（N-LANG-002 FR-005）：快照 ${expected.size} 条 / 实际 ${actual.size} 条")
            if (missing.isNotEmpty()) {
                appendLine("快照有、代码没有（删除或改名都属破坏性变更）：")
                missing.forEach { appendLine("  - $it") }
            }
            if (added.isNotEmpty()) {
                appendLine("代码有、快照没有（新增或改签名）：")
                added.forEach { appendLine("  - $it") }
            }
            appendLine("处理：破坏性变更须先提升 PluginContract.HOST_API_VERSION（FR-002），")
            appendLine("再同步 abi/plugin-api.txt 并随 PR 提交（快照 diff 即评审点）。")
        }
        assertTrue(message, missing.isEmpty() && added.isEmpty())
    }

    /** Gradle 测试工作目录通常是模块目录；也兼容仓库根（`plugin-sdk/plugin-api`）。 */
    private fun moduleDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            for (candidate in listOf(dir, File(dir, "plugin-sdk/plugin-api"))) {
                if (File(candidate, "src/main/java").isDirectory && File(candidate, "abi").isDirectory) {
                    return candidate
                }
            }
            dir = dir.parentFile
        }
        error("找不到 plugin-api 模块目录（测试工作目录异常）")
    }

    private fun parseJava(file: File): List<String> {
        val src = file.readText()
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("//[^\n]*"), " ")

        val pkg = Regex("\\bpackage\\s+([\\w.]+)\\s*;").find(src)?.groupValues?.get(1)
            ?: error("${file.path}: 缺少 package 声明")
        val type = Regex("\\bpublic\\s+(?:(final|abstract|sealed)\\s+)?(class|interface|enum|record)\\s+(\\w+)")
            .find(src)
            ?: error("${file.path}: 没有 public 类型（契约层只允许 public 类型）")

        val mods = type.groupValues[1]
        val kind = type.groupValues[2]
        val name = type.groupValues[3]
        val fqn = "$pkg.$name"
        val body = src.substring(type.range.last + 1)

        val out = mutableListOf("type $fqn $kind" + if (mods.isEmpty()) "" else " $mods")
        // 接口方法隐式 public（源码里不写）；类必须显式 public 才算进 ABI
        val vis = if (kind == "interface" || kind == "record") "(?:public\\s+)?" else "public\\s+"
        val member = "[A-Za-z0-9_.\\[\\]<>?, ]+?"

        Regex("\\bpublic\\s+${Regex.escape(name)}\\s*\\(([^()]*)\\)").findAll(body).forEach { m ->
            out += "ctor $fqn(${normParams(m.groupValues[1])})"
        }
        Regex(
            "\\b" + vis + "(?:(?:static|final|synchronized|native|default)\\s+)*" +
                "(" + member + ")\\s+(\\w+)\\s*\\(([^()]*)\\)\\s*(?:throws\\s+[\\w., ]+)?[;{]",
        ).findAll(body).forEach { m ->
            val ret = m.groupValues[1]
            val fn = m.groupValues[2]
            if (fn == name) return@forEach
            out += "method $fqn#$fn(${normParams(m.groupValues[3])}) ${normType(ret)}"
        }
        Regex(
            "\\b" + vis + "(?:(?:static|final|transient|volatile)\\s+)*" +
                "([A-Za-z0-9_.\\[\\]<>?]+)\\s+(\\w+)\\s*(?:=[^;]*)?;",
        ).findAll(body).forEach { m ->
            out += "field $fqn#${m.groupValues[2]} ${normType(m.groupValues[1])}"
        }

        if (out.size == 1 && kind == "interface") {
            error("${file.path}: 接口 $name 没有任何方法 —— 空契约不算落地")
        }
        return out
    }

    private fun normParams(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.split(",")
            .map { p ->
                val t = p.replace(Regex("@\\w+(\\([^)]*\\))?"), " ")
                    .replace(Regex("\\bfinal\\s+"), " ")
                    .trim()
                if (t.isEmpty()) "" else {
                    val parts = t.split(Regex("\\s+"))
                    if (parts.size >= 2) normType(parts.dropLast(1).joinToString(" ")) else normType(t)
                }
            }
            .filter { it.isNotEmpty() }
            .joinToString(", ")
    }

    private fun normType(raw: String): String {
        var t = raw.trim().replace(Regex("\\s+"), " ").replace("...", "[]")
        t = t.replace(Regex("<[^<>]*>"), "")
        return JAVA_LANG[t] ?: t
    }

    private companion object {
        val JAVA_LANG = mapOf(
            "String" to "java.lang.String",
            "Object" to "java.lang.Object",
            "CharSequence" to "java.lang.CharSequence",
            "Exception" to "java.lang.Exception",
            "Throwable" to "java.lang.Throwable",
        )
    }
}