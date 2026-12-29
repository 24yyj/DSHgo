# dsh-phone-remote V1.4

DSHgo 的电脑端桥接插件。负责把手机请求交给电脑上运行的 dsh 工作台，维持页面/实时连接、登录转接和本地端口穿透；默认继续支持 Tailscale，并新增带配对门禁的校园网/局域网直连。

V1.4 新增校园网直连监听（默认 `0.0.0.0:8125`）：与回环/tailnet 监听分离，所有请求（含 `/__site`、`/__local`、WebSocket）先验证随机配对令牌，再换取 HttpOnly Cookie。同时修复桌面工作台端口发现：收集所有 `desktop-host` / CLI `dsh web` 监听端口，不再只取第一个进程（通常是 8090 minter），解决手机已连上桥接但停在“正在等待电脑上的 DSH 桌面 App”的问题。V1.3 的桌面 CLI 自动发现、Serve 退避与 WebView 兼容修复继续保留。

已有 DSH 任务运行时先不要重启。桥接页面修复可以单独重启桥接生效；CLI 路径与 Serve 退避需要重新加载完整插件，在任务结束后重启桌面端。

## 从 V1.3 升级到 V1.4

1. 使用配套的 `DSHgo-pc-plugin-v1.4.zip`，完整解压。
2. 打开 `pc-plugin` 文件夹，双击 `install.bat`，覆盖更新原有插件。
3. 退出并重新打开 dsh 桌面版。
4. 手机覆盖安装配套 `DSHgo-v1.4.apk`。

原有 Tailscale 安装与账号继续使用，无须额外安装第二套远程工具。若使用自定义配置，请保留并检查配置。首次启动后，插件会生成 `%USERPROFILE%\.dsh\phone-remote-direct.txt`（macOS/Linux 为 `~/.dsh/phone-remote-direct.txt`），里面是校园网直连配对地址。

## 为什么必须升级电脑插件

V1.2 的文件续传需要电脑端提供分块暂存、已确认偏移和最终回执接口；旧插件没有这些能力。新版还修复端口发现、桥接缓存、实时流与 WebSocket 转发问题，并在工作台启动前装载新版手机传输逻辑。

只更新手机 APK 仍能获得手机端 DNS/应用专用 VPN 修复，但要获得完整文件续传和桥接修复，需要两端一起升级。

- 分块 32 KiB–1 MiB 自适应，从 128 KiB 开始；不重复执行消息/最终提交。
- 电脑临时文件流式落盘，网络断开可继续；App/WebView 被杀、桥接重启后需要重新选择文件。
- 单文件协议上限 2 GiB（尚未实测该大小）；最多 8 个暂存上传、总额度 4 GiB。
- 运行时清理 30 分钟无活动暂存；异常退出的临时目录不保证自动回收。
- 图片保持 DSH 原有图片消息协议，不能把分块续传视作所有图片问题已解决。

## 校园网/局域网直连

手机与电脑在同一校园网/可信局域网时，可免 Tailscale 登录与 VPN：

1. 重启 dsh 后打开 `%USERPROFILE%\.dsh\phone-remote-direct.txt`，复制任意一条 `http://<电脑私有IP>:8125/?dsh_direct=…`。
2. 手机：设置 → 连接方式 → 校园网直连 → 粘贴完整配对地址。
3. 离开校园网时切回 Tailscale 隧道。

安全与网络要求：

- 直连端口始终要求随机配对令牌（默认 256 位）；令牌保存在 `phone-remote-direct.json`，重启保持稳定。配对后使用 `HttpOnly; SameSite=Lax` Cookie，查询参数会被 303 剥离。
- 未配对请求返回 401，不会进入桥接自动登录，也访问不到 `/__site`、`/__local` 或 WebSocket。
- 直连走局域网 HTTP，仅建议在可信校园网使用；令牌泄露时删除 `phone-remote-direct.json` 并重启 dsh 重新生成。
- Windows 防火墙需允许 Node.js 在专用/校园网络入站 TCP 8125；校园网开启客户端隔离时无法直连。
- 可用配置：`direct`（默认 `true`）、`directPort`（默认 `8125`）、`directBind`（默认 `0.0.0.0`）、`directToken`（可选自定义令牌）；环境变量 `DSH_PHONE_NO_DIRECT=1` 可关闭直连监听。

## 首次安装（Tailscale 远程/5G）

先安装 [Tailscale](https://tailscale.com/) 并登录与手机相同的 tailnet，再双击 `install.bat`，完成后重启 dsh。仅使用校园网直连时可跳过 Tailscale 登录。

| 组件 | 作用 |
|---|---|
| minter | dsh web 子进程，签发登录 Cookie |
| bridge | 默认 8124，转发页面、文件、实时连接和本地端口请求 |
| serve | 用 tailscale serve 发布到自己的 tailnet |
| direct | 默认 8125，带配对令牌门禁的校园网/局域网直连入口 |

安装脚本更新 `~/.dsh/bundles/dsh-phone-remote` 并注册到已有 dsh profile。重复安装不会产生 lib/lib 或 bridge/bridge。

配置见 `cordis.patch.yml` 中 phone-remote 条目。卸载时从 profile 的 package.json 移除 dsh-phone-remote 依赖，并移除对应配置，再重启 dsh。

完整更新与测试限制见 [V1.4 发布说明](../docs/RELEASE-v1.4.md)。
