> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**已实现（v0.10.18；v0.11.12 补边缘光总闸）** ｜ 优先级：**P2** ｜ 里程碑：**M1** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.10.16 / versionCode 62** ｜ 编制日期：**2026-11-29**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-042` |
| 当前状态 | 已实现（v0.10.18；v0.11.12 补边缘光总闸） |
| 优先级 / 里程碑 | P2 / M1 |
| 标签 | 液态玻璃 · 个性化 · 精调面板 |
| 关联规格 | `FEAT-033`（指示器双样式）、`FEAT-035`（设置分区）、`FEAT-001`（仪表盘玻璃件） |

---

## 1. 目标与范围

液态玻璃此前只有「玻璃强度」单一调节面（0.4~1.6 同步缩放 blur/lens）。用户无法单独控制色散、边缘光、膜感三个正交维度 —— 本规格在设置页玻璃卡新增**三个精调项**，全部实时生效、重启保持、走既有 CompositionLocal 单向数据流。

**范围内**：三参 CompositionLocal + 设置页 UI + AbyssGlassSurface 消费接线。
**范围外**：不动 M3 卡面档（无采样源降级路径）、不动液滴 solidTint（极低 alpha 白纱/黑纱不参与膜浓度缩放）、不动指示器双样式语义（FEAT-033 冻结）。

## 2. 三个精调项

| 参数 | 类型 / 范围 / 默认 | 作用面 | CompositionLocal |
| --- | --- | --- | --- |
| 折射色散 | 开关（默认开） | lens 的 chromaticAberration；与件级 `AbyssGlassStyle.chromaticAberration` 取与（FROSTED 液滴件级已关，不受全局开关影响） | `LocalGlassChromatic` |
| 边缘光泽 | 滑杆 0~100%（默认 100%） | 乘进 `Highlight` 的 alpha（件级 edgeAlpha × 全局系数，夹取 0..1）；0 = 无描边高光 | `LocalGlassEdgeGlow` |
| 边缘渐变光（v0.11.12 补） | 开关（默认开） | **边缘光总闸**：关 = 整栏顶部 1px 三段式 rim 不绘制 + 液滴 `4d abyssLiquidRim` 退化为空 Modifier + `Highlight` alpha 归零（`LocalGlassEdgeGlow` 单点下发 0，三处同一系数） | `LocalGlassEdgeGlow` |
| 玻璃膜浓度 | 滑杆 10~100%（默认 100%） | 缩放整栏 135° 对角渐变 tint（白膜/黑膜）两端 alpha；不影响模糊 / 折射 / 描边 / 内阴影 | `LocalGlassTintOpacity` |

## 3. 功能需求

| 编号 | 需求 | 实现锚点 |
| --- | --- | --- |
| FR-001 | 三参持久化（SharedPreferences：glass_chromatic / glass_edge_glow / glass_tint_opacity），写入即落盘，冷启动回读 | `SettingsRepository` |
| FR-002 | AbyssRoot 统一 provide 三个 CompositionLocal（玻璃件零改动继承 —— 单点接线纪律与 glass 禁散落 API 契约一致） | `AbyssRoot.kt` |
| FR-003 | `AbyssGlassSurface` 消费：effects/highlight/surface 三块的 remember key 各自补参（否则滑杆不重绘） | `Glass.kt` |
| FR-004 | 范围夹取写入（色散布尔 / 光泽 0..1 / 膜 0.1..1）—— UI 传野值也不落脏数据 | `SettingsRepository` setter |
| FR-005 | M3 卡面档与无 lens 档不受三参影响（降级路径观感与参数无关） | `Glass.kt` 早退分支 |
| FR-006 | 边缘渐变光总开关持久化（`glass_edge_light_enabled`，默认 true）；关闭时 `LocalGlassEdgeGlow = 0`，`AbyssGlassSurface` 的顶部 rim 与 `abyssLiquidRim` 在 0 值下**完全不绘制**（不是 alpha 微亮） | `SettingsRepository` / `AbyssRoot.kt` / `Glass.kt` / `AbyssLiquidRim.kt` |

## 4. 验收

- 设置 → 玻璃卡：三个新控件可见，拖动/切换**当前帧即时生效**（底栏玻璃与指示器实时变化）；
- 杀进程重启：三参保持；
- 色散关闭：底栏与 CLEAR 液滴的彩虹边缘消失，模糊与折射仍在；
- 光泽 0%：玻璃描边高光消失，膜色与模糊仍在；
- 膜浓度 10%：整栏近乎全透（背景原色透出），液滴膜观感不变；
- **边缘渐变光关**：栏顶 1px 三段式光带、液滴边缘流光、描边高光三者同帧消失；重开即回；重启保持（v0.11.12）；
- 门禁：spec-lint 249 规格 / ui_text_budget / Actions Build & Test 全绿。

## 5. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-11-29 | 依据 v0.10.16 现状建立三参（色散 / 边缘光泽 / 膜浓度）规格，v0.10.18 落地。 |
| 0.2 | 2026-12-05 | 补「边缘渐变光」总开关（FR-006）：原实现的光泽滑杆只乘 `Highlight` alpha，栏顶 1px rim 与液滴 `4d` 流光不受任何开关约束 → 归零仍见光带。开关走 `LocalGlassEdgeGlow = 0` 单点下发，三处同一系数；`abyssLiquidRim` 增 `glow` 参数（0 = 空 Modifier，静态零 invalidate）。 |
