package com.abyss.tools.core.common.virus

/** 黑名单导入模式（N-VIR-003 FR-005）。 */
enum class BlacklistImportMode {
    /** 严格：任何一行非法即抛异常，整批拒绝（fail-closed，默认）。 */
    STRICT,

    /** 宽松：跳过非法行并记录，导入合法行（用于人工整理的用户名单）。 */
    LENIENT,
}

/**
 * 导入结果。
 *
 * @property imported 成功导入的行数。
 * @property skipped 宽松模式下被跳过的原始行（严格模式下恒为空）。
 */
data class BlacklistImportResult(
    val imported: Int,
    val skipped: List<String>,
)

/**
 * 哈希黑名单独立存储（N-VIR-003 FR-005，纯 JVM）。
 *
 * 与 [HashBlacklistChecker]（内存只读匹配）分工：本类负责**持有 + 编辑 + 导入导出**，
 * 内置条目与用户自定义条目分离，用户条目优先；导出为稳定排序的文本，便于备份 /
 * 跨设备迁移与人工维护。
 *
 * 文本格式（每行一条，`#` 开头为注释，空行忽略）：
 * ```
 * # sha256,描述
 * e3b0c442... , 示例家族.变种
 * ```
 */
class HashBlacklistStore {
    private val builtin = LinkedHashMap<String, String>()
    private val user = LinkedHashMap<String, String>()

    /** 加入内置条目（来自随包分发的基线名单）。非法 sha256 抛异常。 */
    fun addBuiltin(sha256: String, description: String) {
        val key = normalizeOrThrow(sha256)
        builtin[key] = description.trim()
    }

    /** 加入用户自定义条目；同名键覆盖内置。非法 sha256 抛异常。 */
    fun addUser(sha256: String, description: String) {
        val key = normalizeOrThrow(sha256)
        user[key] = description.trim()
    }

    /** 删除用户自定义条目（内置条目不可在此删除）。返回是否确有删除。 */
    fun removeUser(sha256: String): Boolean = user.remove(sha256.lowercase().trim()) != null

    fun contains(sha256: String): Boolean = lookup(sha256) != null

    /** 查询描述；用户条目优先于内置条目。非法 / 未命中返回 null。 */
    fun lookup(sha256: String): String? {
        val key = sha256.lowercase().trim()
        return user[key] ?: builtin[key]
    }

    fun userCount(): Int = user.size

    fun builtinCount(): Int = builtin.size

    /** 内置 + 用户的合并视图（用户覆盖内置），键已规范化。 */
    fun entries(): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        merged.putAll(builtin)
        merged.putAll(user)
        return merged
    }

    /** 导出为文本：按 sha256 升序，稳定可复现（同数据两次导出逐字节相同）。 */
    fun exportToText(): String =
        entries().entries
            .sortedBy { it.key }
            .joinToString(separator = "\n") { "${it.key},${it.value}" }

    /**
     * 从文本导入用户条目（N-VIR-003 FR-005）。
     *
     * STRICT：任一行非法即抛 [IllegalArgumentException]，不产生部分导入。
     * LENIENT：跳过非法行并在 [BlacklistImportResult.skipped] 中返回原始行。
     */
    fun importFrom(
        text: String,
        mode: BlacklistImportMode = BlacklistImportMode.STRICT,
    ): BlacklistImportResult {
        val parsed = mutableListOf<Pair<String, String>>()
        val skipped = mutableListOf<String>()

        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val parts = line.split(',', limit = 2)
            val sha = parts.getOrNull(0)?.trim()?.lowercase().orEmpty()
            val desc = parts.getOrNull(1)?.trim().orEmpty()
            if (!SignatureEntry.isValidSha256(sha)) {
                if (mode == BlacklistImportMode.STRICT) {
                    throw IllegalArgumentException("第 ${index + 1} 行 sha256 非法：${parts.getOrNull(0)?.trim()}")
                }
                skipped += line
                return@forEachIndexed
            }
            parsed += sha to desc
        }

        parsed.forEach { (key, desc) -> user[key] = desc }
        return BlacklistImportResult(imported = parsed.size, skipped = skipped.toList())
    }

    /** 把合并视图装载进 [HashBlacklistChecker]，供判定管线使用。 */
    fun loadInto(checker: HashBlacklistChecker) {
        checker.addAll(entries())
    }

    private fun normalizeOrThrow(sha256: String): String {
        val key = sha256.lowercase().trim()
        require(SignatureEntry.isValidSha256(key)) { "非法 sha256（须 64 字符小写十六进制）：$sha256" }
        return key
    }
}
