package com.abyss.tools.plugin.api.spi;

/**
 * 插件入口契约（N-LANG-002 FR-001）。
 *
 * <p>与 Kotlin 的 {@code com.abyss.tools.plugin.api.AbyssPlugin}（进程内嵌插件占位契约）
 * 同名不同包：那个是宿主内直接实例化的 Kotlin 类型，本接口是跨 {@code DexClassLoader}
 * 的 SPI —— 两者受众不同，不能互相替代。
 *
 * <p>为什么是纯 Java：插件 DEX 由 {@code DexClassLoader} 加载，若契约里出现
 * Kotlin 默认参数 / {@code suspend} / {@code @Serializable}，插件方就必须带上
 * 同版本 Kotlin 运行时与 metadata，否则加载即 {@code NoClassDefFoundError}。
 * 这里只允许 JDK 类型，宿主与插件各自用任意语言实现，但不共享编译期细节。
 *
 * <p>生命周期语义：
 * <ul>
 *   <li>{@link #onInstalled} —— 首次安装后调用一次，用于建目录、写默认配置；</li>
 *   <li>{@link #onEnabled} —— 每次启用（含重启后）调用，用于注册能力；</li>
 *   <li>{@link #onDisabled} —— 停用时调用，必须释放资源，不留后台线程。</li>
 * </ul>
 *
 * <p>任一回调抛异常都由宿主捕获并按「插件失效」处理（fail-closed），不会静默降级。
 */
public interface AbyssPlugin {

    /** 安装后调用一次；{@code host} 只在本次回调内有效。 */
    void onInstalled(AbyssPluginHost host);

    /** 启用时调用；重复启用以宿主状态机为准，实现方需幂等。 */
    void onEnabled(AbyssPluginHost host);

    /** 停用时调用；不得再持有 {@code host} 引用。 */
    void onDisabled();
}