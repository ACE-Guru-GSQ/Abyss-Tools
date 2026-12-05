package com.abyss.tools.plugin.api.spi;

import com.abyss.tools.plugin.api.PluginContract;

/**
 * 宿主 API 版本常量（N-LANG-002 FR-004 / §6）。
 *
 * <p>刻意<b>不</b>在这里写死数字：Java 侧直接读取 Kotlin 单一事实源
 * {@link PluginContract#HOST_API_VERSION}（{@code const val} 在字节码上就是
 * {@code public static final int}）。这样两边不可能漂移，也不需要构建期校验脚本。
 *
 * <p>插件方拿到的版本值来自 {@link AbyssPluginHost} 的实现方，插件不应自行
 * 从这里读——保留本类只是给宿主侧与诊断用。
 */
public final class HostApiConstants {

    private HostApiConstants() {
        // 纯常量门面，禁止实例化
    }

    /** 与 {@code PluginContract.HOST_API_VERSION} 同源，不复制数值。 */
    public static int hostApiVersion() {
        return PluginContract.HOST_API_VERSION;
    }
}