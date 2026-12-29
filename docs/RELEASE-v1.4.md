# DSHgo V1.4 · 校园网直连

手机连上校园网时，不再必须经过 Tailscale。V1.4 新增可选的校园网/局域网直连模式：同一校园网内直接访问电脑端带配对门禁的桥接，手机端不登录 Tailscale、不授权 VPN。

## 新增

- **手机端直连模式**：设置 → 连接方式 → 校园网直连，粘贴电脑端生成的完整配对地址即可。直连时完全跳过 Tailscale 引擎、账号状态、VPN 授权和 tailnet 自动发现。
- **电脑端独立直连入口**：默认监听 `0.0.0.0:8125`，与回环/Tailscale 监听分离。所有直连请求（含 `/__site`、`/__local` 和 WebSocket）先验证随机配对令牌，再进入原有桥接；未配对设备无法触发自动登录。
- **配对文件**：电脑端自动生成 `%USERPROFILE%\.dsh\phone-remote-direct.txt`（macOS/Linux 为 `~/.dsh/phone-remote-direct.txt`），包含当前私有 IPv4 地址对应的完整配对地址。令牌保存在同目录 `phone-remote-direct.json`，重启 dsh 后保持稳定。
- **本机通道适配**：手机端 inspector/文件转发器在直连模式下走电脑直连端口，并自动附带直连 Cookie；Tailscale 模式继续使用 443 + SNI + HTTPS 校验。
- **更准确的设置与诊断**：设置页区分 Tailscale 隧道与校园网直连；直连诊断会隐藏配对令牌；门禁拒绝时提示重新粘贴配对地址，不进入无效重连循环。
- **IPv6 私有段**：HTTP 明文边界在原有 tailnet IPv6 基础上允许 `fc00::/7` 私有 ULA，公网 HTTP 仍拒绝，HTTPS 继续使用系统证书校验。
- **修复“已连接但等待桌面 App”**：桌面工作台端口发现不再只取第一个 `desktop-host` 进程（常常是插件自己的 8090 minter），而是收集所有 `desktop-host` / CLI `dsh web` 监听端口，再由桥接的 Cookie 探测选出真实工作台。

## 使用步骤

1. 电脑端更新到 V1.4 插件并重启 dsh。
2. 打开 `%USERPROFILE%\.dsh\phone-remote-direct.txt`，复制任意一条完整配对地址（形如 `http://192.168.1.10:8125/?dsh_direct=…`）。
3. 手机安装 V1.4 APK，进入 **设置 → 连接方式 → 校园网直连**，粘贴完整配对地址并保存。
4. 返回主界面即可直连。离开校园网时，在「连接方式」切回 **Tailscale 隧道**。

电脑防火墙需允许 Node.js 在专用/校园网络入站（默认 TCP `8125`）。校园网若开启客户端隔离，设备之间无法互访，本功能无法绕过，只能使用 Tailscale。

## 安全边界

- 配对令牌为 256 位随机值，比较时先做 SHA-256 摘要再使用常量时间比较。
- 首次用配对地址访问时，直连端口验证查询参数并换取 `HttpOnly; SameSite=Lax` Cookie，再以 303 相对跳转剥离地址中的令牌。
- 所有直连请求，包括静态站点、本机端口代理和 WebSocket 升级，都必须先通过门禁；WebSocket 升级额外校验同源 `Origin`。
- 直连是局域网 HTTP，仅建议在可信校园网使用。令牌等同于工作台访问权，请勿发给他人；泄露时删除 `phone-remote-direct.json` 并重启 dsh 可重新生成。
- 可用 `direct: false` 或环境变量 `DSH_PHONE_NO_DIRECT=1` 关闭电脑端直连监听；原有 Tailscale 路径不受影响。

## 验证与限制

- 自动化回归 43 项通过，覆盖直连令牌门禁、配对重定向、WebSocket Cookie/同源校验、配对文件生成、`DirectConfig` 地址/令牌边界、原有桥接/上传/移动端 UI 回归。
- 已用 Go 1.27.5 + Android NDK 23.1.7779620 从 `tailscale-android-main` 源码生成 `libtailscale.aar`（arm64-v8a + armeabi-v7a），并成功运行 `phone-app/build.bat` 生成 `DSHRemote.apk`。
- APK 已通过 `apksigner` v2/v3 签名校验，`aapt2 dump badging` 确认为 `com.dsh.remote` v1.4（versionCode 7），包含 arm64-v8a / armeabi-v7a 两个 `libgojni.so`。
- 为适配最新 `libtailscale` Java API，移除了已不存在的 `getPlatformDNSConfig()` 覆写标记，并把旧的 `onDNSConfigChanged` 改为 `onAndroidNetworkChanged(ifname, networkHandle, gateway, dnsConfig)`；Go 编译使用 `not_tailscale_go` + `ts_omit_cachenetmap` 标签。
- 尚未在真实手机/校园网/防火墙/客户端隔离环境下实测；APK 使用构建机自动生成的签名密钥，不等同于作者官方发布签名。
- 电脑端直连提示仅枚举私有 IPv4 地址；如校园网使用其他可达地址，可手动填写私有网络地址或 HTTPS 地址。

## 升级方式

1. 电脑端重新运行 `pc-plugin/install.bat`，退出并重新打开 dsh 桌面版。
2. 手机安装 V1.4 APK。若旧版使用不同签名，覆盖安装会失败，需要先卸载旧版（会清除 App 内设置和登录状态）。
3. 仅使用 Tailscale 的用户无需改任何配置；直连监听默认开启但带配对门禁。
