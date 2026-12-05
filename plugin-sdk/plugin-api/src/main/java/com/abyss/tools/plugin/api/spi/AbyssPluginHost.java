package com.abyss.tools.plugin.api.spi;

/**
 * 插件可见的宿主能力面（N-LANG-002 FR-004，受限代理）。
 *
 * <p>刻意做窄：插件只能读自己的配置、经由 {@link ShellGateway} 执行命令，
 * 拿不到 Context / Binder / 文件系统句柄。窄接口的价值是「能力可审计」——
 * 每加一个方法都必须过 {@code HOST_API} 版本门禁（N-LANG-002 FR-002）。
 */
public interface AbyssPluginHost {

    /** 当前插件 id，与 manifest 的 {@code id} 一致。 */
    String pluginId();

    /** 读取本插件配置 JSON（宿主侧已做大小与编码校验；无配置时返回 {@code "{}"}）。 */
    String readConfig();

    /**
     * 覆写本插件配置 JSON。
     *
     * @throws IllegalArgumentException 非法 JSON 或超过配额时抛出，插件应捕获并提示用户。
     */
    void writeConfig(String json);

    /** Shizuku shell 网关代理；调用前宿主已校验授权状态。 */
    ShellGateway shell();
}