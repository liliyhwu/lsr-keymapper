# LSR 键鼠映射（LSR Keymapper）

基于开源项目 **esp32-keymapper**（GPL-3.0）改的 LSR 主题版本：把键盘鼠标的操作转成手机屏幕上的触摸，用于**离线单机手游**。手机不需要 root。

- 原项目：esp32-keymapper（作者 Gzzsfs），许可证 GPL-3.0（见 `LICENSE`），原作者署名保留在 `Update.java` / `app.h` 的 NOTICE 里
- LSR 版起步于主题化改名（改名、包名、图标、关闭自动更新），此后已独立演进：
  视角自愈重按、滑动键 A/B 双轨迹、经典档手势模型等均为 LSR 独有或先行实现，
  同时持续挑选合并上游修复（见下文「与上游的功能差异」）

## 交付物

| 文件 | 说明 |
|---|---|
| `LSR.apk` | 安卓 APP，包名 `com.lsr.keymapper`，minSdk 26（Android 8.0+）；版本号见「设定 → 关于」 |
| `firmware-LSR-<日期序号>.bin` | 触控板固件，版本即文件名（如 2026122403 = 12 月 24 日第 3 版）；APK 内嵌同一份固件 |
| `LSR-PC.exe` | Windows 电脑端，PE32+ x86-64，无安装、双击即用 |

产物统一放 `dist/`（不入 git）；固件与 APK 必须配套使用，APK 烧录页内嵌的固件与同批 `.bin` 哈希一致。

## 方案：单板 + 电脑

只用一块板（触控板），键鼠插电脑：

```
键盘鼠标 ──USB──> 电脑（LSR-PC 读键）
                     │  USB 线，板子的 COM 口
                     ▼
                    板子（HID 触控）──USB──> 手机
```

- 板子的两个 USB 口同时用：一个接手机（输出触控），一个接电脑（收按键）
- 手机 APP 只负责：编辑键位、悬浮球、给板子推键位档、烧固件
- 键位档存在手机里，换电脑不用重设；也能用分享码在手机之间搬

## 和原版的差异

- 应用名 `HYA` → `LSR`；包名 `com.diy.keymapper` → `com.lsr.keymapper`（可以和原版共存）
- 自适应图标：矢量前景（LSR + 青色弧线）+ 深色渐变背景 + Android 13 单色层
- 通知渠道、常驻通知、安装提示里的软件名改成 LSR
- 关闭 APP 和 PC 端的自动更新（原版会自动从作者服务器换成 keymapper 的包）
- 板子 USB 序列号同时接受 `HYA####` 和 `LSR####`，老固件照常识别
- 全界面繁体 → 简体，台湾用词改成大陆用词
- 键位存档：分享码（`LSR1.` 开头的文字）+ 文件导出/导入，支持整套或单套分享
- 导入前给账单（几套、重名改名、触点超上限、合并会不会爆），可合并或替换全部（替换前自动备份）
- 崩溃日志存文件，最多留 10 份，可从「设定 → 诊断」整段分享
- 单板化：信号链改成「键鼠 → 电脑 → 板子 → 手机」，烧录页只留触控板，固件清单过滤掉键鼠板固件

## 与上游的功能差异（持续维护）

以下为 LSR 独有或实现方式不同的功能；未列出的部分跟随上游（最近合并至上游 `d5c0d70`，固件 2026122201 的 iOS 拖动修复）：

**映射核心（common/mapper）**
- 视角自愈重按：同一根手指连续转 4 秒原地松一帧再按回（`LOOK_ANCHOR_MS`），防安卓系统手势取消触点后视角锁死；接力换指时计时从新指按下起算
- 视角断触自愈与起步补位合并版：`look_reanchor` 自愈与上游安卓 catchup 共存，接力交接带 `relay_guarded/relay_moving` 护栏
- 经典档（JOY_CLASSIC）为 LSR 自有实现：长按 ±2px 微动（安卓端靠稳态节流停住）、每次按下随机落点与推出深度、可选 A/B 手势模型混合（`joy_group/joy_swap/joy_s_gain`，自然度决定换套频率）
- 滑动键 A/B 双轨迹：`SW_TRACK_A/B/SW_RANDOM/SW_AUTO` 四种模式、B 轨迹独立时长与弯曲（profile 版本 4）、随机模式避免连续重复、半途重按沿同一轨迹接续、每毫秒单帧限速
- 长按微动参数与上游不同：`KEY_JITTER_PX 2`、间隔 90–200ms；游走参数 `JOY_WANDER_PX 10 / R .07`
- 拟真三档（竞技/自然/深度）引擎与上游同源，深度档预设保持 LSR 参数（70/13/72/58/10/MIX/50）

**固件（touch-side）**
- `#KM` 触点快照、`#SCHED` 映射耗时、`#TOUCH` 安卓按放诊断行（PC 诊断版落盘 `%TEMP%\keymapper-pc.log`）
- iOS 垫底手指默认位置为 LSR 实测值；网页/APP 空白板预设视角安卓单指、iOS 双指接力（`X-Look-Mode` 随 `/api/profile` 下发）

**APP / 网页 / PC**
- 全界面电竞风深色主题；曲线分页（JoyConfig/JoyCurveView）与上游同源
- 分享码 + 导入账单 + 崩溃日志（见上节）；关闭自动更新
- PC 诊断版：断线状态清理、卡键回放修复（F1/F2）、全量烧录

**合并上游的原则**：输入板（S3-A）提交不移植（LSR 单板方案键鼠走 PC）；S3-B 提交逐个评估后移植，冲突以 LSR 定制行为为准、上游修复语义保留；每次合并跑 `tests/run.sh` 全量回归。


## 签名与备份

2.0.1 起用**自己生成的密钥**签名（`signing/lsr-release.jks`，3072 位 RSA，有效期到 2059 年）：

```
SHA-256  28:2A:2B:CF:9A:9E:54:CA:4D:C7:19:0F:A7:75:B9:B7:91:9A:55:7B:77:A4:98:9E:54:36:DA:24:44:91:14:85
SHA-1    10:8D:F6:CE:7B:E5:B0:1E:22:A5:65:EB:C0:2A:1A:5E:FA:57:02:53
```

- `bash tools/sign-info.sh`：打印当前密钥和已构建 APK 的指纹，两边一致才装得上
- `bash tools/new-keystore.sh [口令]`：重新生成密钥（会覆盖旧的，旧包就再也升级不了）
- `android-app/build.sh` 会自动读 `signing/keystore.properties`；文件不在时才退回 debug 签名

**从 debug 签名换成自有签名的那一次，必须卸载旧版**（Android 不允许同包名换签名覆盖安装），
卸载会清掉手机上的键位和设定。顺序是：先在 APP 里「导出全部到文件」或复制分享码 → 卸载 → 装新包 → 导入回来。

密钥和口令一起备份，至少两个地方（电脑 + 网盘）。丢了以后只能卸载重装，每次升级都要清数据。

## 固件编译说明

- LSR 固件由本仓库自行编译（ESP-IDF 5.5.1，`./idf.sh touch-side build` ＋ `tools/make-firmware.sh`），APK 内嵌同批 `.bin`，哈希一致。
- 「映射落点随机」在 `common/mapper/profile.h` 的 `PROFILE_RADIUS_DEFAULT 5`；改半径重编固件再刷即可，APP 不用动。

## 接线与烧录教学（保姆级）

> 安装包与固件都在本仓库 Releases（`lsr-app-<versionCode>.apk` + `update.signed`）；已经装过 LSR 的手机走应用内更新即可。

### 要买什么

| 东西 | 规格 | 数量 |
|---|---|---|
| 开发板 | 黑色 **YD-ESP32-S3**（ESP32-S3-DevKitC-1 相容，N8R8 或 N16R8 都行） | 1 块（LSR 单板方案） |
| USB 数据线 | 能传数据的 Type-C 线 | 2 根（手机、电脑各一） |
| 杜邦线 | 仅上游双板硬件参考需要 | 2 根（LSR 方案不用） |

### 方案一：双板（上游原版硬件方案，LSR 不提供 S3-A 固件）

```
键盘鼠标 ──USB──> S3-A（读键，UART）──GPIO17→GPIO18 / GND→GND──> S3-B ──USB──> 手机
```

- 仅作硬件参考：LSR 只维护「单板 + 电脑」链路，输入板（S3-A）固件不在本仓库交付范围
- 接线就两根：**A 的 GPIO17 → B 的 GPIO18**，**GND → GND**
- A 板背面 USB-OTG 焊盘要短接（短接后 A 的 USB 口对外输出 5V，**不能接电脑或充电器**）

### 方案二：单板 + 电脑（LSR 方案，只用 S3-B）

```
键盘鼠标 ──USB──> Windows（LSR-PC.exe）──USB 线（S3-B 的 COM 口）──> S3-B ──USB──> 手机
```

- 键盘鼠标插 Windows 电脑，`LSR-PC.exe` 通过 USB 线（S3-B 的 COM 口）发指令
- S3-B 插手机，转成触摸；不用焊接、不用杜邦线

## 使用步骤

1. 手机装 `LSR.apk`，允许「USB」「悬浮窗」「通知」权限
2. S3-B 用数据线接手机，APP 里状态变成「遊戲模式」
3. 打开悬浮球 → 进游戏 → 长按悬浮球编辑键位，把按键圈拖到游戏按钮上 → 保存
4. 开启悬浮球即生效

## 2.0.9 正式版（固件 2026122404 / versionCode 40）

- **固件命名**：烧录页「固件」两个选项改为 **正式版L**（内建在本版 APK 里的 LSR 固件，默认）与 **正式版C**（服务器源头固件，和网页烧录器同一份）。不再叫「测试版／正式版」。
- **轮盘拟真只保留经典**：竞技／自然／深度在真机会锁视角（推轮盘时视角与其他键无响应），多轮排查未在板端定位到根因（USB 上报与风格无关、human 引擎只写槽 0、本地压力测试干净），按约定先禁用：
  - 板端 `app_set_joy_cfg` 与 NVS 载入一律转经典（旧 APP／网页请求也兜住），转档只保留延迟抬手与斜跑随机；
  - APP 风格选项只剩「经典」，旧存档的自然档载入时自动转经典；
  - 引擎代码、预设表与回归测试全部保留，定位修复后把标签加回即可重新开放。
- 发布走应用内更新：`python3 tools/lsr_release.py --apk android-app/build/LSR.apk --notes "…" --gh --repo liliyhwu/lsr-keymapper`。

## 应用内更新（OTA）

APP 打开时自动检查 GitHub Releases 上的签名清单（10 分钟节流），支持灰度百分比、最低版本强制更新、断点续传、SHA-256 与签名校验，下载完直接弹系统安装器；下载失败时可跳浏览器/夸克网盘兜底。PC 端不自动更新。

**一次性配置**

1. 更新签名密钥在 `.tools/release-key/{main,backup}.pem`（ECDSA P-256，`tools/update_sign.py keys` 生成）。**私钥不入库，务必另行备份**；丢了就再也签不出已装 APP 认可的清单，只能换钥后让用户手动重装。
2. 公钥已写入 `Update.java` 的 `KEYS`。2026-12-24 换过一次钥：**测试38 及以前内置的是原作者公钥，收不到本通道，需手动装一次换钥版（测试39+）**，之后才能 OTA。
3. 托管仓库已定为 `liliyhwu/lsr-keymapper`（公开，源码即本仓库 main 分支），`Update.java` 的 `GH_REPO` 已指向它；换仓库时只改这一处常量再出包。

**每次发布**

```sh
# 1. 正常构建 APK（版本号递增）
# 2. 生成清单与 ASCII 文件名附件（产物在 dist/release/）
python3 tools/lsr_release.py --apk android-app/build/LSR.apk \
  --notes "1. 修复……\n2. 合入上游……"
#    可选：--rollout 10（先推 10%）、--force（本版强制）、--min 38（低于 38 强制）
#          --quark "https://pan.quark.cn/s/xxx" --quark-code abcd（网盘兜底）
# 3. 按脚本提示，把 lsr-app-<code>.apk 和 update.signed 传到同一个正式 Release
#    （tag 如 v2.0.8-39；不能是 Draft/Prerelease，否则 latest/download 固定地址 404）
#    已登录 gh 可加 --gh --repo 用户名/仓库名 自动发布。
```

APP 读取的固定地址：`https://github.com/liliyhwu/lsr-keymapper/releases/latest/download/update.signed`。
清单格式与字段见 `Update.java` 类注释；`tests/update_test.py` 覆盖验签、防回滚、续传与强制更新逻辑。

**国内连不上 GitHub 是正常的**：清单和安装包都会依序试「直连 → 镜像」（`Mirror.java` 的 `PREFIX`，目前是 `gh-proxy.com`、`ghproxy.net`），每台手机记住上次成功的那条线路，下次先试它。镜像只是转发——清单有 ECDSA 签名、安装包有 SHA-256，镜像改不了内容，最多是取不到；某个镜像挂了改 `PREFIX` 即可。读清单的超时压到 8/10 秒，连不上就快点换源，不会对着「检查中」等半分钟。

## 2.0.11（固件 2026122405 / versionCode 43）

经典档 Android 轮盘「末端生理微抖」，两层都加（C 方案）：

1. **推出末端颤弧**：推出最后三分之一加一段约 12Hz 的侧向微颤，包络在起点与落点都归零——落点精确不变、不留残差；有录制手势时幅度减半（录制本身已带颤）。
2. **按住末端微抖**：稳态节流后指尖不再完全定死，每 50ms 补一步低频漂移＋细颤；幅度跟随录制手势的漂移（`drift_r`），录得太稳用 0.6px 下限兜底、1.6px 上限封顶，不改方向判定；只改坐标不开新段，上报率留在稳态保活附近，不像拟真档那样洪泛。

两层都只作用于 Android 经典档；PC/网页与录制回放语义不变。回归：`test_android_touch` 新增 `test_hold_drift`（颤弧侧向反号次数、微抖幅度区间、抬手干净、非 Android 不进 quiet）；`test_modes` 的稳态断言由「严格静止」改为经典档「锚点 3px 内」、其余风格仍严格静止——这是预期行为变更，不是放宽。

## 2.0.12（固件 2026122501 / versionCode 44）

- **微抖幅度调到看得见**：2.0.11 的按住微抖环半径只有 1px（封顶 1.6px）、单步 0.3–0.8px，落到手机整数像素上经常同一格，肉眼看不出。现默认环半径 2px、封顶 3px、下限 1.2px，单步约 1px 跨过整数像素；颤弧峰值 0.9→1.8px（有录制 0.45→0.9px）。3px 对 r≈150px 的方向偏角≈1.1°，远小于八向扇区半宽 22.5°，不影响方向判定。
- **修斜跑按住定住冲突**：`sprint_jitter>0` 斜跑按住时 `wander` 每帧清 `joy_quiet`，进不了 quiet 微抖分支，而经典稳态的段式微动又被 `!android_touch` 门控——Android 斜跑稳态原先完全定住。现稳态分支对 Android 补同一套 50ms 微抖。
- 回归：`test_hold_drift` 幅度区间断言更新（摆幅 1–6.5px、锚点 4.5px 内），新增 W+A+Shift 斜跑按住微抖与三键抬手断言。

## 2.0.13（固件 2026122502 / versionCode 45）

- 微抖再加大到明显可见：按住环半径默认 3.5px、封顶 5px、下限 2px；单步位移封顶 2.5px（守住每毫秒限速、观感不跳点）；颤弧峰值 3px（有录制 1.5px）。5px 对 r≈150px 方向偏角≈1.9°，仍远小于八向扇区半宽。
- 回归断言同步：摆幅 2–10.5px、锚点 6.5px 内、斜跑摆幅 2–12px。

## 自己重新编译

```sh
# 安卓（需要 .tools/android：JDK17、build-tools 34、platform-34）
./android-app/build.sh          # 产物 android-app/build/LSR.apk

# 电脑端（需要 .tools/zig/zig，0.17.1）
./windows-app/build.sh          # 产物 windows-app/build/keymapper-pc.exe
```

## 风险提示

线上对战类游戏一般不允许外设映射，用它可能被判违规甚至封号，自己掂量。只建议离线单机或自己调试用。

按 GPL-3.0，如果你把修改后的版本发给别人，需要一并提供源码和许可证，并保留原作者署名；不能去掉署名后当成自己原创去卖。
