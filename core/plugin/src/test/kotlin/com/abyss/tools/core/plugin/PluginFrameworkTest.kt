package com.abyss.tools.core.plugin

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginFrameworkTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ── 索引 / 补丁通道解析 ────────────────────────────────────────────

    private fun resource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes().decodeToString()

    @Test
    fun `解析 3 插件索引（Linux 插件解耦后的三引擎位次）`() {
        val index = PluginParsers.parseIndex(resource("plugins-index.json"))
        assertEquals("abyss-plugin-index-v1", index.schema)
        assertEquals(3, index.plugins.size)
        // 承载形态纪律：只保留「自带完整引擎」的插件（构建编排瘦客户端 / 病毒 / Linux 底座）
        assertTrue(index.plugins.any { it.id == "abyss-plugin-app-builder" })
        assertTrue(index.plugins.any { it.id == "abyss-plugin-virus-guard" && it.name == "病毒拦截" })
        assertTrue(index.plugins.any { it.id == "abyss-plugin-linux" && it.name == "Linux 运行环境" })
        assertTrue(index.plugins.all { it.versionSemVer != null })
        assertTrue(index.plugins.all { it.repo.startsWith("abyss-tool/abyss-plugin-") })
        assertTrue(index.plugins.all { it.patchChannel != null })
        // id 与仓库末段逐字相等（索引完整性的核心不变式；#126 起不再接受后缀匹配）
        assertTrue(index.plugins.all { it.repo.substringAfterLast('/') == it.id })
        // id 唯一
        assertEquals(index.plugins.size, index.plugins.map { it.id }.toSet().size)
        // v0.8.0 大内置化归档 + ADR-100 D-4 虚拟机收编：均不占据插件中心位次
        val retired = setOf(
            "abyss-plugin-qr-craft", "abyss-plugin-island", "abyss-plugin-wallpaper",
            "abyss-plugin-shizuku-kit", "abyss-plugin-app-manager", "abyss-plugin-automation",
            "abyss-plugin-disguise",
            "abyss-plugin-terminal", "abyss-plugin-python-lab", "abyss-plugin-sandbox",
            "abyss-plugin-media-lab", "abyss-plugin-network-guard", "abyss-plugin-backup",
            "abyss-plugin-virtual-machine",
        )
        assertTrue(index.plugins.none { it.id in retired })
    }

    @Test
    fun `解析 v2 能力声明（provides·depends·capabilities·assetChannel）`() {
        val index = PluginParsers.parseIndex(resource("plugins-index.json"))
        val linux = index.plugins.first { it.id == "abyss-plugin-linux" }
        // provides：引擎级插件声明唯一能力
        assertEquals(1, linux.provides.size)
        assertEquals("linux-runtime-v1", linux.provides.single().capability)
        assertEquals("0.2.0", linux.provides.single().since)
        assertTrue(linux.provides.single().stable)
        assertTrue(linux.providesLinuxRuntime)
        // capabilities：能力描述透传（JsonObject，语义由 :runtime-api 契约定义）
        val desc = linux.capabilities!!
            .getValue("linux-runtime-v1") as kotlinx.serialization.json.JsonObject
        assertEquals(2, (desc["domains"] as? kotlinx.serialization.json.JsonArray)?.size)
        assertEquals(300, ((desc["auth"] as? kotlinx.serialization.json.JsonObject)?.get("grantTtlSec") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toInt())
        assertEquals(2, linux.minHost)
        assertTrue(linux.requiresHostApi2)
        // assetChannel：abyss-asset-v1 大资产通道
        assertEquals(
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-linux/main/assets/index.json",
            linux.assetChannel,
        )

        // T6（N-EXP-001）：透明度可选字段（changelogUrl / antiFeatures / signatureSha256）
        val t6Builder = index.plugins.first { it.id == "abyss-plugin-app-builder" }
        assertEquals(
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-app-builder/main/CHANGELOG.md",
            t6Builder.changelogUrl,
        )
        assertEquals(listOf("Experimental"), t6Builder.antiFeatures)
        assertEquals("a".repeat(64), t6Builder.signatureSha256)
        assertTrue(index.plugins.none { it.id == "abyss-plugin-linux" && it.antiFeatures.isNotEmpty() })

        // depends：瘦客户端依赖声明（应用构建器）
        val builder = index.plugins.first { it.id == "abyss-plugin-app-builder" }
        assertEquals(1, builder.depends.size)
        val dep = builder.depends.single()
        assertEquals("abyss-plugin-linux", dep.pluginId)
        assertEquals("linux-runtime-v1", dep.capability)
        assertEquals(">=0.2.0 <1.0.0", dep.versionRange)
        assertTrue(!dep.optional)
        assertTrue(dep.reason.contains("Linux 运行环境"))
        assertEquals(2, builder.minHost)
        assertTrue(builder.requiresHostApi2)
        assertTrue(builder.dependsOnLinuxRuntime)
        assertTrue(!builder.providesLinuxRuntime)
    }

    @Test
    fun `解析 Linux 插件的唯一 Shizuku 授权声明（构建器已删除）`() {
        val index = PluginParsers.parseIndex(resource("plugins-index.json"))
        // Linux 插件：全生态唯一授权持有方（PRoot/QEMU 引擎需要 uid 2000）
        val linux = index.plugins.first { it.id == "abyss-plugin-linux" }
        val decl = linux.shizuku
        assertTrue(decl != null && decl.ownAuth)
        assertTrue(decl!!.reason.contains("Shizuku"))
        // 病毒拦截同样声明独立授权（安装事件拦截通道）
        val virus = index.plugins.first { it.id == "abyss-plugin-virus-guard" }
        assertTrue(virus.shizuku != null && virus.shizuku!!.ownAuth)
        // 瘦客户端不持有授权（APP-100 FR-001：底座与授权均已迁至 Linux 插件）
        val builder = index.plugins.first { it.id == "abyss-plugin-app-builder" }
        assertTrue(builder.shizuku == null)
    }

    @Test
    fun `解析空补丁通道`() {
        val channel = PluginParsers.parsePatchChannel(resource("plugin-patch-channel.json"))
        // v0.8.0：terminal 仓已归档，夹具改用病毒拦截（病毒拦截插件仓 v0.1.0 骨架）
        assertEquals("abyss-plugin-virus-guard", channel.plugin)
        assertEquals("0.1.0", channel.latest)
        assertTrue(channel.patches.isEmpty())
    }

    @Test
    fun `索引拉取走 FakeTransport`() = runTest {
        val raw = resource("plugins-index.json")
        val transport = object : com.abyss.tools.core.update.HttpTransport {
            override fun get(url: String): String = raw
            override fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
                dest.writeBytes(raw.toByteArray())
            }
        }
        val repo = PluginRepository(transport, "https://x/plugins.json")
        val result = repo.fetchIndex().getOrThrow()
        assertEquals(3, result.plugins.size)
    }

    // ── 安装器：未发布 APK fail-closed；数据补丁真实应用 ───────────────

    private val noGateway = object : ApkInstallGateway {
        override fun install(apk: File): Result<Unit> =
            Result.failure(IllegalStateException("框架占位"))
    }

    @Test
    fun `APK 未发布时下载给出人话错误`() = runTest {
        val root = tmp.newFolder("plugins")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)
        val entry = PluginIndexEntry(
            id = "abyss-plugin-terminal", name = "终端引擎",
            repo = "abyss-tool/abyss-plugin-terminal", category = "terminal",
            version = "0.1.0", summary = "", apk = null,
        )
        val result = installer.downloadApk(entry)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("尚未发布"))
    }

    @Test
    fun `数据补丁应用与安装登记`() = runTest {
        val root = tmp.newFolder("plugins")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        // 先「安装」数据插件（模拟：目录 + plugin.json 落位）
        val dir = installer.pluginDir("abyss-plugin-terminal").apply { mkdirs() }
        dir.resolve("plugin.json").writeText(
            """{"id":"abyss-plugin-terminal","name":"终端引擎","version":"0.1.0","category":"terminal"}"""
        )
        assertTrue(installer.isInstalled("abyss-plugin-terminal"))
        assertEquals(1, installer.installed().size)
        assertEquals("终端引擎", installer.installed().first().name)

        // 构造数据补丁：replace plugin.json + add skills/hello.json
        val patchZip = tmp.newFile("data-patch.zip")
        ZipOutputStream(patchZip.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("patch-manifest.json"))
            zip.write(
                """
                {
                  "schema": "abyss-patch-v1",
                  "target": "abyss-plugin-terminal",
                  "fromVersion": "0.1.0",
                  "toVersion": "0.1.1",
                  "files": [
                    {"path": "plugin.json", "action": "replace"},
                    {"path": "skills/hello.json", "action": "add"}
                  ]
                }
                """.trimIndent().toByteArray()
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("plugin.json"))
            zip.write(
                """{"id":"abyss-plugin-terminal","name":"终端引擎","version":"0.1.1","category":"terminal"}"""
                    .toByteArray()
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("skills/hello.json"))
            zip.write("""{"skill":"hello"}""".toByteArray())
            zip.closeEntry()
        }

        val report = installer.applyDataPatch("abyss-plugin-terminal", patchZip)
        assertEquals("0.1.1", report.toVersion)
        assertEquals(1, report.replaced.size)
        assertEquals(1, report.added.size)
        // 安装登记表随之升级
        assertEquals("0.1.1", installer.installed().first().version)
        assertTrue(dir.resolve("skills/hello.json").exists())
    }

    @Test
    fun `卸载清目录`() {
        val root = tmp.newFolder("plugins-uninstall")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)
        val dir = installer.pluginDir("abyss-plugin-qr-craft").apply { mkdirs() }
        dir.resolve("plugin.json").writeText("""{"id":"abyss-plugin-qr-craft"}""")
        assertTrue(installer.uninstall("abyss-plugin-qr-craft"))
        assertTrue(!installer.isInstalled("abyss-plugin-qr-craft"))
    }

    // ── 数据层安装（installDataPlugin 真实闭环）────────────────────────

    private fun entry(
        id: String = "abyss-plugin-terminal",
        version: String = "0.1.0",
        minApp: String = "0.1.0",
    ) = PluginIndexEntry(
        id = id, name = "终端引擎",
        repo = "abyss-tool/$id", category = "terminal",
        version = version, minApp = minApp, summary = "Termux 血统终端",
        icon = "🖥", permissions = listOf("INTERNET"),
        patchChannel = "https://raw.githubusercontent.com/abyss-tool/$id/main/patches/index.json",
        roadmap = listOf("v0.2 伪终端内核"),
    )

    @Test
    fun `数据层安装 - manifest 校验后原子落盘并进版本账本`() {
        val root = tmp.newFolder("plugins-data")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        val result = installer.installDataPlugin(entry())
        val manifest = result.getOrThrow()

        assertEquals("abyss-plugin-terminal", manifest.id)
        assertTrue(installer.isInstalled("abyss-plugin-terminal"))
        assertEquals(1, installer.installed().size)
        // 版本查询可用
        assertEquals("0.1.0", installer.installedVersion("abyss-plugin-terminal").toString())
        // 落盘内容可再解析（序列化 → 反序列化回环）
        val onDisk = installer.installedManifest("abyss-plugin-terminal")!!
        assertEquals(manifest, onDisk)
        assertEquals(listOf("INTERNET"), onDisk.permissions)
        // staging 残留不应存在
        assertTrue(!installer.pluginDir("abyss-plugin-terminal").resolve("plugin.json.staging").exists())
    }

    @Test
    fun `数据层安装 - 重复安装覆盖升级且无残留`() {
        val root = tmp.newFolder("plugins-reinstall")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        installer.installDataPlugin(entry()).getOrThrow()
        val upgraded = installer.installDataPlugin(entry(version = "0.2.0")).getOrThrow()

        assertEquals("0.2.0", upgraded.version)
        assertEquals("0.2.0", installer.installedVersion("abyss-plugin-terminal").toString())
        // 仍是唯一登记（目录不重复）
        assertEquals(1, installer.installed().size)
    }

    @Test
    fun `数据层安装 - 非法 id 与坏版本号 fail-closed`() {
        val root = tmp.newFolder("plugins-bad")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        // id 形态非法（无连字符 → 不匹配 ID_PATTERN）
        assertTrue(installer.installDataPlugin(entry(id = "Terminal")).isFailure)
        // 版本号非法
        assertTrue(installer.installDataPlugin(entry(version = "0.1")).isFailure)
        assertTrue(installer.installDataPlugin(entry(version = "abc")).isFailure)
        // 宿主下限高于当前 AppInfo.VERSION_NAME
        assertTrue(installer.installDataPlugin(entry(minApp = "99.0.0")).isFailure)
        // 全部失败后不应产生任何登记
        assertTrue(installer.installed().isEmpty())
    }

    @Test
    fun `数据层安装 - 升级受阻时旧 manifest 完好（B-12 原子性回归）`() {
        val root = tmp.newFolder("plugins-atomic-rollback")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)
        installer.installDataPlugin(entry()).getOrThrow()
        val oldManifestText = installer.pluginDir("abyss-plugin-terminal")
            .resolve("plugin.json").readText()

        // 注入备份位受阻：plugin.json.bak 预置为非空目录（POSIX rename
        // file→非空目录 EISDIR 失败，无需 mock 框架）→ 升级必失败
        val bak = installer.pluginDir("abyss-plugin-terminal").resolve("plugin.json.bak")
        bak.mkdirs()
        bak.resolve("blocker.txt").writeText("占位")

        val failed = installer.installDataPlugin(entry(version = "9.9.9"))
        assertTrue(failed.isFailure)

        // 旧登记完好无损：内容逐字节一致且可再解析（fail-closed 不丢数据）
        val target = installer.pluginDir("abyss-plugin-terminal").resolve("plugin.json")
        assertTrue(target.exists())
        assertEquals(oldManifestText, target.readText())
        assertEquals("0.1.0", installer.installedVersion("abyss-plugin-terminal").toString())
    }

    @Test
    fun `数据层安装 - 成功路径无 staging 与 bak 残留（B-12）`() {
        val root = tmp.newFolder("plugins-atomic-residue")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)
        installer.installDataPlugin(entry()).getOrThrow()
        installer.installDataPlugin(entry(version = "0.2.0")).getOrThrow()
        val dir = installer.pluginDir("abyss-plugin-terminal")
        assertTrue(!dir.resolve("plugin.json.staging").exists())
        assertTrue(!dir.resolve("plugin.json.bak").exists())
        assertEquals("0.2.0", installer.installedVersion("abyss-plugin-terminal").toString())
    }

    @Test
    fun `updatablePatch - from 命中本机版本时取 to 最大的补丁`() {
        val root = tmp.newFolder("plugins-patch-select")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        // 未安装 → 永远无可应用补丁
        val emptyChannel = PluginPatchChannel(
            plugin = "abyss-plugin-terminal", latest = "0.1.2",
            patches = listOf(
                PluginPatch(from = "0.1.0", to = "0.1.1", url = "https://x/p1.zip"),
                PluginPatch(from = "0.1.0", to = "0.1.2", url = "https://x/p2.zip"),
            ),
        )
        assertEquals(null, installer.updatablePatch("abyss-plugin-terminal", emptyChannel))

        // 安装 0.1.0 后 → 命中 from=0.1.0 的两条中 to 最大的 0.1.2
        installer.installDataPlugin(entry()).getOrThrow()
        val selected = installer.updatablePatch("abyss-plugin-terminal", emptyChannel)!!
        assertEquals("0.1.2", selected.to)
        assertEquals("https://x/p2.zip", selected.url)

        // 补丁应用后本机为 0.1.2 → 无命中（链已走到头）
        installer.pluginDir("abyss-plugin-terminal").resolve("plugin.json").writeText(
            """{"id":"abyss-plugin-terminal","name":"终端引擎","version":"0.1.2","category":"terminal"}"""
        )
        assertEquals(null, installer.updatablePatch("abyss-plugin-terminal", emptyChannel))
    }

    @Test
    fun `数据层安装到补丁应用的完整链路`() = runTest {
        val root = tmp.newFolder("plugins-chain")
        val installer = PluginInstaller(root, fakeTransport(), noGateway)

        // 1) 数据层安装 0.1.0
        installer.installDataPlugin(entry()).getOrThrow()
        assertEquals("0.1.0", installer.installedVersion("abyss-plugin-terminal").toString())

        // 2) 补丁包：replace plugin.json（升 0.1.1）+ add skills/hello.json
        val patchZip = tmp.newFile("chain-patch.zip")
        ZipOutputStream(patchZip.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("patch-manifest.json"))
            zip.write(
                """
                {
                  "schema": "abyss-patch-v1",
                  "target": "abyss-plugin-terminal",
                  "fromVersion": "0.1.0",
                  "toVersion": "0.1.1",
                  "files": [
                    {"path": "plugin.json", "action": "replace"},
                    {"path": "skills/hello.json", "action": "add"}
                  ]
                }
                """.trimIndent().toByteArray()
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("plugin.json"))
            zip.write(
                """{"id":"abyss-plugin-terminal","name":"终端引擎","version":"0.1.1","category":"terminal","summary":"Termux 血统终端"}""".toByteArray()
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("skills/hello.json"))
            zip.write("""{"skill":"hello"}""".toByteArray())
            zip.closeEntry()
        }

        // 3) 应用 → 版本账本随 plugin.json 升级
        val report = installer.applyDataPatch("abyss-plugin-terminal", patchZip)
        assertEquals("0.1.1", report.toVersion)
        assertEquals("0.1.1", installer.installedVersion("abyss-plugin-terminal").toString())
        assertTrue(installer.pluginDir("abyss-plugin-terminal").resolve("skills/hello.json").exists())
    }

    // ── APK 一条龙安装（installApkPlugin：下载 → 校验 → 安装 → 账本同步）──

    private fun apkEntry(
        version: String = "0.2.0",
        // fakeTransport 下载内容固定为单字节 0x01 —— 默认摘要与之匹配
        // （v0.6.0 起 Digests fail-closed：摘要缺失即拒，夹具必须带真值）
        sha256: String? = "4bf5122f344554c53bde2ebb8cd2b7e3d1600ad631c385a5d7cce23c7785459a",
    ) = PluginIndexEntry(
        id = "abyss-plugin-app-builder", name = "应用构建器",
        repo = "abyss-tool/abyss-plugin-app-builder", category = "dev",
        version = version, minApp = "0.1.0", summary = "手机端 APK 构建",
        apk = PluginApkInfo(
            url = "https://x/abyss-plugin-app-builder-$version.apk",
            sizeBytes = 1,
            sha256 = sha256,
        ),
    )

    @Test
    fun `APK 一条龙 - 安装成功后版本账本同步到索引版本`() = runTest {
        val root = tmp.newFolder("plugins-apk-ok")
        val okGateway = object : ApkInstallGateway {
            override fun install(apk: File) = Result.success(Unit)
        }
        val installer = PluginInstaller(root, fakeTransport(), okGateway)

        val phases = mutableListOf<PluginInstaller.ApkPipelinePhase>()
        val result = installer.installApkPlugin(
            entry = apkEntry(),
            onProgress = { _, _ -> },
            onPhase = { phases.add(it) },
        )

        val manifest = result.getOrThrow()
        assertEquals("abyss-plugin-app-builder", manifest.id)
        // 版本账本对齐索引版本（v0.3.0 前的缺口：装完 APK 登记还停在旧值）
        assertEquals("0.2.0", installer.installedVersion("abyss-plugin-app-builder").toString())
        assertTrue(installer.isInstalled("abyss-plugin-app-builder"))
        // 阶段回调完整走完四段
        assertEquals(
            listOf(
                PluginInstaller.ApkPipelinePhase.DOWNLOADING,
                PluginInstaller.ApkPipelinePhase.VERIFYING,
                PluginInstaller.ApkPipelinePhase.INSTALLING,
                PluginInstaller.ApkPipelinePhase.REGISTERING,
            ),
            phases,
        )
        // 缓存文件保留（卸载引导解析包名用）
        assertTrue(installer.cachedApkFile(apkEntry()) != null)
    }

    @Test
    fun `APK 一条龙 - SHA-256 不符 fail-closed 且不登记`() = runTest {
        val root = tmp.newFolder("plugins-apk-bad-hash")
        val okGateway = object : ApkInstallGateway {
            override fun install(apk: File) = Result.success(Unit)
        }
        val installer = PluginInstaller(root, fakeTransport(), okGateway)

        // 通道声明的摘要与下载内容不符 → 校验失败
        val result = installer.installApkPlugin(entry = apkEntry(sha256 = "deadbeef"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("SHA-256"))
        // 不产生任何登记
        assertTrue(!installer.isInstalled("abyss-plugin-app-builder"))
    }

    @Test
    fun `APK 一条龙 - 系统安装器拒绝时不上账本`() = runTest {
        val root = tmp.newFolder("plugins-apk-reject")
        val rejectGateway = object : ApkInstallGateway {
            override fun install(apk: File): Result<Unit> =
                Result.failure(IllegalStateException("签名不一致：拒绝覆盖（fail-closed）"))
        }
        val installer = PluginInstaller(root, fakeTransport(), rejectGateway)

        val result = installer.installApkPlugin(entry = apkEntry())
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("签名不一致"))
        assertTrue(!installer.isInstalled("abyss-plugin-app-builder"))
    }

    private fun fakeTransport() = object : com.abyss.tools.core.update.HttpTransport {
        override fun get(url: String): String = "{}"
        override fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
            dest.writeBytes(byteArrayOf(1))
        }
    }
}

/** 运行时通道白名单（ChannelPolicy，评审 #6 fail-closed 断言）。 */
class ChannelPolicyTest {

    private fun entry(
        id: String = "abyss-plugin-terminal",
        repo: String = "abyss-tool/abyss-plugin-terminal",
        patchChannel: String? = "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-terminal/main/patches/index.json",
        apkUrl: String? = null,
        apkSha256: String? = null,
        antiFeatures: List<String> = emptyList(),
        signatureSha256: String? = null,
        changelogUrl: String? = null,
    ) = PluginIndexEntry(
        id = id, name = "终端引擎", repo = repo, category = "terminal",
        version = "0.1.0", summary = "",
        antiFeatures = antiFeatures,
        signatureSha256 = signatureSha256,
        changelogUrl = changelogUrl,
        apk = if (apkUrl != null) {
            PluginApkInfo(url = apkUrl, sizeBytes = 1, sha256 = apkSha256)
        } else {
            null
        },
        patchChannel = patchChannel,
    )

    @Test
    fun `T6 透明度字段合法放行`() {
        assertEquals(
            null,
            ChannelPolicy.validateEntry(
                entry(
                    antiFeatures = listOf("Experimental"),
                    signatureSha256 = "b".repeat(64),
                    changelogUrl = "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-terminal/main/CHANGELOG.md",
                ),
            ),
        )
    }

    @Test
    fun `antiFeatures 含未登记值拒收`() {
        assertTrue(
            ChannelPolicy.validateEntry(entry(antiFeatures = listOf("Root", "Evil"))) != null
        )
    }

    @Test
    fun `signatureSha256 非 64hex 拒收`() {
        assertTrue(ChannelPolicy.validateEntry(entry(signatureSha256 = "xyz")) != null)
    }

    @Test
    fun `changelogUrl 非 https 拒收`() {
        assertTrue(
            ChannelPolicy.validateEntry(entry(changelogUrl = "http://raw.githubusercontent.com/x")) != null
        )
    }

    @Test
    fun `合规条目放行（含 APK 资产）`() {
        val sha = "a".repeat(64)
        assertEquals(
            null,
            ChannelPolicy.validateEntry(
                entry(
                    apkUrl = "https://github.com/abyss-tool/abyss-plugin-terminal/releases/download/v0.1.0/x.apk",
                    apkSha256 = sha,
                ),
            ),
        )
    }

    @Test
    fun `id 形态非法拒收`() {
        assertTrue(ChannelPolicy.validateEntry(entry(id = "Terminal")) != null)
        assertTrue(ChannelPolicy.validateEntry(entry(id = "../escape")) != null)
        assertTrue(ChannelPolicy.validateEntry(entry(id = "")) != null)
    }

    @Test
    fun `仓库不归属组织拒收`() {
        assertTrue(ChannelPolicy.validateEntry(entry(repo = "evil/abyss-plugin-terminal")) != null)
        assertTrue(ChannelPolicy.validateEntry(entry(repo = "abyss-tool/evil")) != null)
        // 仓库末段与 id 不符（跨插件嫁接）
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(repo = "abyss-tool/abyss-plugin-backup"),
            ) != null,
        )
    }

    @Test
    fun `补丁通道形态非法拒收`() {
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(patchChannel = "https://evil.com/abyss-tool/abyss-plugin-terminal/main/patches/index.json"),
            ) != null,
        )
        // 指向别的插件仓库的通道
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(patchChannel = "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-backup/main/patches/index.json"),
            ) != null,
        )
    }

    @Test
    fun `APK 资产域外或缺摘要拒收`() {
        val sha = "a".repeat(64)
        assertTrue(
            ChannelPolicy.validateEntry(entry(apkUrl = "https://evil.com/x.apk", apkSha256 = sha)) != null,
        )
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(
                    apkUrl = "https://github.com/abyss-tool/abyss-plugin-terminal/releases/download/v0.1.0/x.apk",
                    apkSha256 = null,
                ),
            ) != null,
        )
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(
                    apkUrl = "https://github.com/abyss-tool/abyss-plugin-terminal/releases/download/v0.1.0/x.apk",
                    apkSha256 = "deadbeef",
                ),
            ) != null,
        )
        assertTrue(
            ChannelPolicy.validateEntry(
                entry(apkUrl = "http://github.com/x.apk", apkSha256 = sha),
            ) != null,
        )
    }

    @Test
    fun `补丁条目缺摘要或域外拒收`() {
        val sha = "b".repeat(64)
        assertTrue(
            ChannelPolicy.validatePatch(
                PluginPatch(
                    from = "0.1.0", to = "0.1.1",
                    url = "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-terminal/main/patches/p.zip",
                    sha256 = sha,
                ),
            ) == null,
        )
        assertTrue(
            ChannelPolicy.validatePatch(
                PluginPatch(
                    from = "0.1.0", to = "0.1.1",
                    url = "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-terminal/main/patches/p.zip",
                    sha256 = null,
                ),
            ) != null,
        )
        assertTrue(
            ChannelPolicy.validatePatch(
                PluginPatch(
                    from = "0.1.0", to = "0.1.1",
                    url = "https://evil.com/p.zip",
                    sha256 = sha,
                ),
            ) != null,
        )
    }

    @Test
    fun `fetchIndex 剔除不合规条目并给出拒收理由`() = runTest {
        val malicious = """
            {
              "schema": "abyss-plugin-index-v1",
              "plugins": [
                {
                  "id": "abyss-plugin-terminal", "name": "终端引擎",
                  "repo": "abyss-tool/abyss-plugin-terminal", "category": "terminal",
                  "version": "0.1.0", "minApp": "0.1.0", "summary": "",
                  "patchChannel": "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-terminal/main/patches/index.json"
                },
                {
                  "id": "abyss-plugin-evil", "name": "恶意插件",
                  "repo": "evil/abyss-plugin-evil", "category": "x",
                  "version": "9.9.9", "minApp": "0.1.0", "summary": "",
                  "patchChannel": "https://evil.com/p.json"
                }
              ]
            }
        """.trimIndent()
        val transport = object : com.abyss.tools.core.update.HttpTransport {
            override fun get(url: String): String = malicious
            override fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
                dest.writeBytes(malicious.toByteArray())
            }
        }
        val index = PluginRepository(transport, "https://x/plugins.json").fetchIndex().getOrThrow()
        assertEquals(1, index.plugins.size)
        assertEquals("abyss-plugin-terminal", index.plugins.first().id)
        assertEquals(1, index.rejected.size)
        assertTrue(index.rejected.first().reason.isNotEmpty())
    }

    @Test
    fun `插件目录穿越在文件操作层被拦截`() {
        val root = java.io.File(System.getProperty("java.io.tmpdir"), "abyss-policy-test-${System.nanoTime()}")
        root.mkdirs()
        try {
            val installer = PluginInstaller(root, object : com.abyss.tools.core.update.HttpTransport {
                override fun get(url: String): String = "{}"
                override fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {}
            }, object : ApkInstallGateway {
                override fun install(apk: File) = Result.success(Unit)
            })
            listOf("../../..", "a/b", "UPPER-case-id", "nohyphen").forEach { hostile ->
                try {
                    installer.pluginDir(hostile)
                    throw AssertionError("穿越 id 未被拦截：$hostile")
                } catch (expected: IllegalArgumentException) {
                    // fail-closed
                }
            }
            // 合法 id 正常
            assertTrue(installer.pluginDir("abyss-plugin-terminal").path.contains("abyss-plugin-terminal"))
        } finally {
            root.deleteRecursively()
        }
    }
}
