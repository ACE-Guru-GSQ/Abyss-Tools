package com.abyss.tools.plugin.api.spi;

/**
 * shell 执行结果（不可变值对象，N-LANG-002 FR-001）。
 *
 * <p>{@code stdout}/{@code stderr} 永远非 {@code null}：插件侧不必写空判断，
 * 也就不会因为"漏判 null"在低端机上崩溃。
 */
public final class ShellResult {

    private final int exitCode;
    private final String stdout;
    private final String stderr;

    public ShellResult(int exitCode, String stdout, String stderr) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? "" : stdout;
        this.stderr = stderr == null ? "" : stderr;
    }

    /** 退出码；{@code 0} 表示成功，{@code 124} 表示超时（{@code SHL-005}）。 */
    public int exitCode() {
        return exitCode;
    }

    public String stdout() {
        return stdout;
    }

    public String stderr() {
        return stderr;
    }

    /** 语义糖：只有退出码为 0 才算成功；不按输出内容猜测。 */
    public boolean succeeded() {
        return exitCode == 0;
    }

    @Override
    public String toString() {
        return "ShellResult{exitCode=" + exitCode
                + ", stdoutLength=" + stdout.length()
                + ", stderrLength=" + stderr.length() + '}';
    }
}