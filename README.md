# 外星仔助手（EtBoosterHook）

仅保留**外星仔加速器**（`com.etalien.booster`）功能的独立 LSPosed / Xposed 模块，用于修复 3.17.x（以 3.17.10 为目标）下「免广告领时长」失效。

## 功能
- 免广告领时长：拦截激励视频展示回调，直接伪造完成/奖励回调；广告加载失败时也会走兜底合成回调。
- 绕过应用内本地限制：每日调用次数、30 秒调用间隔、64 位设备检查。
- 每次伪造带有新的 `transId`，避免旧模块使用固定 `transId=null` 造成补发接口去重失败。
- 拦截 `PcAdCallbackBackupResponse.getIsVerify()` 返回 true，避免「领取失败」提示。

## 构建
GitHub Actions 自动构建（`.github/workflows/build.yml`），或本地执行：

```bash
bash build.sh
```

产物：`build/EtBoosterHook-v1.1.apk`

## 安装与找不到模块的处理
1. 安装 `EtBoosterHook-v1.1.apk`，安装后桌面会出现「外星仔助手」图标，先打开一次确认已安装成功。
2. 打开 LSPosed 管理器 → 模块 → 找到「外星仔助手」（包名 `top.etalien.hook`）并启用。
   - 若之前装过旧版本导致「签名不一致」无法覆盖安装，请先卸载旧版「外星仔助手」再装新版。
   - 自 v1.1.5 起使用仓库内固定签名 keystore，后续版本可直接覆盖升级。
   - 如果列表没刷新：强行停止 LSPosed 管理器后重开，或重启手机。
   - 也可以在模块页筛选/搜索包名 `top.etalien.hook`。
3. 在作用域中只勾选「外星仔加速器」（`com.etalien.booster`）。
4. 强行停止并重新打开外星仔加速器。

## 说明
- 模块包名：`top.etalien.hook`，入口：`top.etalien.hook.MainHook`。
- 旧式 Xposed API（api-82）模块，同时兼容 LSPosed 与经典 Xposed。
- 仅声明 `com.etalien.booster` 作用域，不包含 HookVip 的任何其他应用功能。
