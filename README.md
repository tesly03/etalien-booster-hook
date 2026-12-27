# 外星仔助手（EtBoosterHook）

仅保留**外星仔加速器**（`com.etalien.booster`）功能的独立 LSPosed 模块，用于修复 3.17.x（以 3.17.10 为目标）下「免广告领时长」失效。

## 重要：模块格式
v2.4 起改用 **libxposed 现代 API 101** 模块格式（`META-INF/xposed/module.prop` + `java_init.list`），与 LSPosed 2.x 的模块识别方式一致，解决旧式 `assets/xposed_init` 在 LSPosed 2.x 中不显示/无法启用的问题。

## 功能
- 免广告领时长：拦截激励视频展示回调，直接伪造完成/奖励回调；广告加载失败时也会走兜底合成回调。
- 绕过应用内本地限制：每日调用次数、30 秒调用间隔、64 位设备检查。
- 每次伪造带有新的 32 位十六进制 `transId`（与穿山甲 SDK 的 `trans_id` 格式一致），避免固定 `null` 被补发接口拒绝。
- 伪造回调后立即将广告流程状态置为 `FloorReward`，并主动 finish 穿山甲广告 Activity，无需等广告播完；页面 200ms 后读到成功状态。
- 修复 libxposed API 101 下 `proceed(Object[])` 传原始类型参数可能失败的问题，改用原地修改 Bundle 后 `proceed()`。
- 广告展示时直接反射调用穿山甲 `TTRewardVideoActivity.q(0)`，让 SDK 自己走奖励校验/上报流程（生成 trans_id 并触发其服务端回调），3.5 秒内未成功再降级为伪造回调。
- 额外 Hook 流程消费端（`RewardVideoHelper` 的 ETADFlow setter、手机任务页 P0、PC 首页/翻译页的 ETADFlow UI 处理），伪造奖励期间一律把 WaitReward/NoReward 映射为 FloorReward，确保不弹「获取奖励失败，请重试」。
- 拦截 `PcAdCallbackBackupResponse.getIsVerify()` 返回 true，避免「领取失败」提示。

## 构建
GitHub Actions 自动构建（`.github/workflows/build.yml`），或本地执行：

```bash
bash build.sh
```

产物：`build/EtBoosterHook-v2.4.apk`

## 安装
1. 先卸载旧版「外星仔助手」（如装过），再安装 `EtBoosterHook-v2.4.apk`。
2. 打开 LSPosed 管理器 → 模块 → 找到「外星仔助手」（包名 `top.etalien.hook`）并启用。
   - 列表中不显示时：强行停止 LSPosed 管理器后重开，或重启手机。
   - 模块页搜索包名 `top.etalien.hook`。
3. 在作用域中只勾选「外星仔加速器」（`com.etalien.booster`）。
4. 强行停止并重新打开外星仔加速器。
5. 设备上需 LSPosed 2.x（支持 libxposed API 101）。

## 说明
- 模块包名：`top.etalien.hook`，现代 API 入口：`top.etalien.hook.ModernEntry`。
- 仅声明 `com.etalien.booster` 作用域，不包含 HookVip 的任何其他应用功能。
