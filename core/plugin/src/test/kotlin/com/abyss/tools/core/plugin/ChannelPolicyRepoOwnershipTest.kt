package com.abyss.tools.core.plugin

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #126：`repo` 末段必须与插件 id **逐字相等**。
 *
 * 旧实现用 `endsWith` 判定，于是 `abyss-tool/abyss-plugin-old-app-manager` 能挂到
 * `app-manager` 名下通过校验 —— 索引条目、安装记录、依赖解算都按 id 认插件，
 * 用户看到熟悉的插件名，装的是另一个仓的字节。这里把「逐字相等」固化成用例，
 * 顺带锁住补丁通道归属与 repo 末段同口径（两处判定不能各自漂移）。
 */
class ChannelPolicyRepoOwnershipTest {

    private fun entry(
        id: String,
        repo: String,
        patchChannel: String? = null,
    ) = PluginIndexEntry(
        id = id,
        name = "测试插件",
        repo = repo,
        category = "tools",
        version = "1.0.0",
        patchChannel = patchChannel,
    )

    @Test
    fun `末段逐字相等 通过`() {
        val why = ChannelPolicy.validateEntry(entry("app-manager", "abyss-tool/abyss-plugin-app-manager"))
        assertNull("合规条目不应被拒，实测理由：$why", why)
    }

    @Test
    fun `id 只是末段后缀 拒收（旧 endsWith 会放行）`() {
        // endsWith("app-manager") 对 "abyss-plugin-old-app-manager" 成立，逐字相等不成立
        val why = ChannelPolicy.validateEntry(entry("app-manager", "abyss-tool/abyss-plugin-old-app-manager"))
        assertNotNull("子串冒充必须被拒", why)
        assertTrue("拒收理由要说清是逐字相等问题 → $why", why!!.contains("逐字相等"))
    }

    @Test
    fun `末段多出尾巴 拒收`() {
        assertNotNull(ChannelPolicy.validateEntry(entry("app-manager", "abyss-tool/abyss-plugin-app-manager-v2")))
    }

    @Test
    fun `补丁通道必须落在同一个末段仓库`() {
        val ok = entry(
            "app-manager",
            "abyss-tool/abyss-plugin-app-manager",
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-app-manager/main/patches/index.json",
        )
        val whyOk = ChannelPolicy.validateEntry(ok)
        assertNull("合规条目不应被拒，实测理由：$whyOk", whyOk)

        val foreign = entry(
            "app-manager",
            "abyss-tool/abyss-plugin-app-manager",
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-old-app-manager/main/patches/index.json",
        )
        assertNotNull("别人的补丁通道不能被认领", ChannelPolicy.validateEntry(foreign))
    }
}