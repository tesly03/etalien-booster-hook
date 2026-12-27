# 外星仔助手（EtBoosterHook）

仅保留**外星仔加速器**（`com.etalien.booster`）功能的独立 LSPosed 模块，修复 3.17.x（目标 3.17.10）下「免广告领时长」失效。

## 模块格式
使用 **libxposed 现代 API 101**（`META-INF/xposed/module.prop` + `java_init.list`），与 LSPosed 2.x 的模块识别方式一致。

## 工作原理
外星仔的时长由服务端记账，App 自己的 `postADRewardBackup` 补发接口在伪造回调时返回 HTTP 500，
所以只伪造 UI 回调只会「显示成功但不到账」。本模块改为**让广告网络自己走真实奖励流程**：

- 在每个 GroMore 自定义适配器的「展示」回调后约 0.3 秒，直接调用该适配器的「奖励」回调，
  使广告网络执行自己的奖励校验与服务端上报（SSV），服务端才会真正记账。
- 已覆盖的广告网络触发器：

  | 广告网络 | 触发器 |
  |---|---|
  | 贝子 beizi | `BeiZiCustomRewardVideoLoader$1$1.onRewardedVideoAdShown → onRewarded` |
  | 灵叶 linye / PTG | `cj.mobile.ad.FWSDK$7$1.onAdShow → onRewardVerify` |
  | 灵叶（GroMore 适配层） | `cj.mobile.help.gromore.LYRewardLoader$2.onShow → onReward` |
  | 优量汇 GDT | `v0.q$a.onADShow → onReward` |
  | 穿山甲自定义适配 | `OctopusRewardLoader$1$1.onRewardVideoAdShown → onRewarded` |
  | 快手 KS（跳转类广告） | `u0.m$b` 捕获 listener 后在展示时触发 `onRewardVerify()` |
  | 穿山甲 Pangle 直投 | 展示时调用 `TTRewardVideoActivity.q(int)` 奖励入口 |

- 未覆盖的广告网络**不再伪造成功**，广告会正常播完，由广告网络给出真实奖励回调后再关闭，
  保证「显示成功」一定对应「真实到账」。
- 每次广告轮次使用独立 token，上一轮的定时器不会污染下一轮。
- 保留：绕过每日次数、30 秒间隔、64 位检查；`getIsVerify()` 强制 true 避免失败提示。

同时适用于两个入口：
- PC 加速 →「看广告 领时长」（RewardVideoType.PC，加可暂停时长）
- 手游加速 → 右上角「免」（RewardVideoType.MOBILE，24 小时免费会员）

## 构建
GitHub Actions 自动构建（`.github/workflows/build.yml`），或本地：

```bash
bash build.sh
```

产物：`build/EtBoosterHook-v3.0.apk`

## 安装
1. 安装 `EtBoosterHook-v3.0.apk`。
2. LSPosed 管理器 → 模块 → 启用「外星仔助手」（包名 `top.etalien.hook`）。
3. 作用域只勾选「外星仔加速器」（`com.etalien.booster`）。
4. 强行停止并重开外星仔加速器。

## 判断是否真的到账
看 App 顶部「可暂停时长」是否按 20/30 分钟实际增加，以及阶段次数（x / 9）是否前进。
LSPosed 日志过滤 `EtBoosterHook`：
- `adn reward triggered: ...` → 触发器命中
- `GENUINE reward callback arrived` → 广告网络给出了真实奖励
- `no adn trigger for this network` → 该网络未覆盖，广告播完等真实奖励

## 说明
- 模块包名：`top.etalien.hook`，入口：`top.etalien.hook.ModernEntry`
- 仅声明 `com.etalien.booster` 作用域，不包含 HookVip 的任何其他应用功能
