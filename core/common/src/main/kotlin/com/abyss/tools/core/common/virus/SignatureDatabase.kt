package com.abyss.tools.core.common.virus

import com.abyss.tools.core.common.SemVer
import java.util.concurrent.ConcurrentHashMap

/**
 * 单条本地特征（N-VIR-003 FR-001/FR-002）。
 *
 * sha256 必须为 64 字符小写十六进制（与 [ScanSubject.sha256] 同一规范），
 * 强制小写避免大小写混用导致的漏判。
 *
 * @property name 特征名（如 ClamAV 家族的 `Win.Trojan.Xxx-1`），用于展示与审计。
 * @property severity 命中后的严重度，默认 MALICIOUS（本地特征库为权威恶意特征）。
 */
data class SignatureEntry(
    val sha256: String,
    val name: String,
    val severity: Verdict = Verdict.MALICIOUS,
) {
    init {
        require(isValidSha256(sha256)) { "非法 sha256（须 64 字符小写十六进制）：$sha256" }
        require(name.isNotBlank()) { "特征名不得为空" }
    }

    companion object {
        fun isValidSha256(value: String): Boolean =
            value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
    }
}

/**
 * 特征库分片存储抽象（N-VIR-003 FR-002）。
 *
 * 把全量特征按 sha256 前 [SignatureDatabase.SHARD_PREFIX_LEN] 位十六进制切成若干分片，
 * 查找时只读取命中的单个分片，不把全量库一次性载入内存
 * （300MB 全量库对移动端内存是重负担）。
 *
 * 上层用文件 / SQLite 实现；测试用 [InMemorySignatureShardStore]。
 * 实现必须是纯 JVM、不做网络 IO（IO 边界由调用方负责）。
 */
interface SignatureShardStore {
    /** 当前已落盘的分片前缀集合。 */
    fun shardPrefixes(): Set<String>

    /** 读取单个分片的全部条目；不存在返回空列表。 */
    fun readShard(prefix: String): List<SignatureEntry>

    /** 覆盖写入单个分片。 */
    fun writeShard(prefix: String, entries: List<SignatureEntry>)

    /** 删除单个分片。 */
    fun removeShard(prefix: String)

    /** 清空全部分片（用于全量替换）。 */
    fun removeAll()
}

/** 内存分片存储：单测与默认实现用，行为与文件实现一致（纯 JVM）。 */
class InMemorySignatureShardStore : SignatureShardStore {
    private val shards = ConcurrentHashMap<String, List<SignatureEntry>>()

    override fun shardPrefixes(): Set<String> = shards.keys.toSet()

    override fun readShard(prefix: String): List<SignatureEntry> = shards[prefix] ?: emptyList()

    override fun writeShard(prefix: String, entries: List<SignatureEntry>) {
        shards[prefix] = entries.toList()
    }

    override fun removeShard(prefix: String) {
        shards.remove(prefix)
    }

    override fun removeAll() {
        shards.clear()
    }
}

/**
 * 版本化本地签名库（N-VIR-003 FR-001/FR-002/FR-004）。
 *
 * - FR-001：库带 SemVer 版本号与更新时间戳，供差量链（[SignaturePatchPlanner]）做 from/to 衔接。
 * - FR-002：查找只加载命中分片（[shardCache] 惰性缓存），支持按需分片查询。
 * - FR-004：暴露 [freshness] 供上层判断是否过期并显著提示。
 *
 * 纯 JVM：持久化交给 [SignatureShardStore]，本类不直接做文件 / 网络 IO。
 */
class SignatureDatabase(
    val dbVersion: String,
    val updatedAtMs: Long,
    private val shardStore: SignatureShardStore,
) {
    private val shardCache = ConcurrentHashMap<String, List<SignatureEntry>>()

    init {
        require(SemVer.parse(dbVersion) != null) { "特征库版本必须是合法 SemVer：$dbVersion" }
    }

    /**
     * 按 sha256 查找特征；只读取命中分片（默认走缓存）。
     *
     * 输入大小写不敏感；非法 sha256（非 64 位小写十六进制）直接返回 null，
     * 不抛异常（扫描路径不应因脏输入中断）。
     */
    fun lookup(sha256: String): SignatureEntry? {
        val normalized = sha256.lowercase().trim()
        if (!SignatureEntry.isValidSha256(normalized)) return null
        return loadShard(shardKey(normalized)).firstOrNull { it.sha256 == normalized }
    }

    fun contains(sha256: String): Boolean = lookup(sha256) != null

    /** 加载单个分片（带缓存）。分片号 = 规范化 sha256 的前两位。 */
    fun loadShard(prefix: String): List<SignatureEntry> =
        shardCache.computeIfAbsent(prefix) { shardStore.readShard(it).toList() }

    /** 清空分片缓存：差量更新写入新分片后调用，确保后续查找读到新数据。 */
    fun refreshCache() {
        shardCache.clear()
    }

    /** 已落盘分片数（不触发全量加载）。 */
    fun shardCount(): Int = shardStore.shardPrefixes().size

    /** 全量条目数（用于 UI 展示，会遍历分片；扫描路径不走这里）。 */
    fun entryCount(): Int = shardStore.shardPrefixes().sumOf { shardStore.readShard(it).size }

    fun freshness(nowMs: Long, policy: FreshnessPolicy = FreshnessPolicy()): FreshnessAssessment =
        SignatureFreshnessEvaluator.evaluate(updatedAtMs, nowMs, policy)

    companion object {
        /** 分片前缀长度（sha256 前 N 位十六进制）。 */
        const val SHARD_PREFIX_LEN = 2

        /** 从 sha256 派生分片号；输入大小写不敏感。 */
        fun shardKey(sha256: String): String = sha256.lowercase().trim().take(SHARD_PREFIX_LEN)
    }
}
