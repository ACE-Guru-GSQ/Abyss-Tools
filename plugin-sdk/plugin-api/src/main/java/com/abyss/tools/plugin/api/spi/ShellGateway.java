package com.abyss.tools.plugin.api.spi;

/**
 * Shizuku shell 网关的插件侧视图（N-LANG-002 FR-004）。
 *
 * <p>同步阻塞语义：调用线程即执行线程，插件不得在 UI 线程调用。超时由网关
 * 兜底（{@code SHL-005}），超时后进程被回收，返回 {@code exitCode = 124}。
 */
public interface ShellGateway {

    /**
     * 执行一条 shell 命令。
     *
     * @param command   命令文本；只允许单条，禁止拼接（宿主侧做模板化校验）
     * @param timeoutMs 超时毫秒；{@code <= 0} 视为非法参数
     * @return 执行结果，永不为 {@code null}；超时/拒绝都折算成非零 exitCode
     */
    ShellResult exec(String command, int timeoutMs);
}