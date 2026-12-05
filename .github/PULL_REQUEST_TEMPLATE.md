<!-- 提交前请先跑一遍 bash tools/local_gate.sh（或 --jvm），并把实际输出贴到「验证证据」 -->

## 变更要点

<!-- 这个 PR 做了什么、为什么；复杂改动请分点 -->

## 关联

- 规格编号（如有）：<!-- 如 SHL-003 / FEAT-027 / N-LANG-001 -->
- 关联 issue：<!-- #123 / Closes #456 -->

## 验证证据

<!-- 贴出 local_gate 或 CI 的实际输出；fork PR 可贴自己 fork 上的 workflow run 链接 -->

```
$ bash tools/local_gate.sh --jvm
...（粘贴实际输出）
```

## 未做事项

<!-- 明确不在本 PR 范围的内容，避免评审误判 -->

## 自查

- [ ] 提交信息为 Conventional commits + 中文描述
- [ ] 改动只做一件事（门禁 PR 未夹带业务改动 / 业务 PR 未改门禁）
- [ ] 未单独升降工具链版本
- [ ] 已跑 `bash tools/local_gate.sh`（或 `--jvm`）
