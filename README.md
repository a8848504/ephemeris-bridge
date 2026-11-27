# 汇聚网关星历同步

云端和现场端各运行一个进程，可以通过 Windows 桌面界面或 Java 17 命令行启动。汇聚网关作为 TCP 客户端，主动连接这两个进程。系统运行只依赖厂家的 HTTP 星历接口、汇聚网关和现场 Redis。

```text
厂家 HTTP 接口 → 云端 cloud → 汇聚网关 → 本地 local → Redis EPHEMERIS_KEY
                            数据流向 →
```

| 运行方式 | 配置 | 工作内容 |
| --- | --- | --- |
| 云端 `cloud` | `config/cloud.example.properties` | 启动时获取原始二进制星历，周期刷新，沿每条网关连接推送一份完整快照。 |
| 本地 `local` | `config/local.example.properties` | 在 TCP 5000 接收汇聚帧，校验和组包，完成后用一次 Redis SET 替换星历。 |

## Windows 桌面界面

从 [GitHub Releases](https://github.com/a8848504/ephemeris-bridge/releases/latest) 下载并双击 `EphemerisBridge-Windows-x64.exe`。EXE 内置 Java 17，每次启动时会把运行时展开到当前用户的临时目录。

1. 现场机器选 **现场端 · 写入 Redis**，填写监听端口、Redis 主机、端口、数据库编号、凭据和存储格式。云服务器选 **云端 · 获取星历**，填写厂家的完整下载地址、取数和推送周期。桌面预设监听端口分别为现场 7115、云端 7100。
2. 已有部署配置可以用 **导入配置** 载入对应角色的 `.properties` 文件。选择 **保存配置** 可供下次使用。Windows 将两个角色分别保存到 `%LOCALAPPDATA%\Ruida\EphemerisBridge\config`，其中可能包含厂家令牌和 Redis 密码。
3. 点击 **启动服务** 会保存参数并打开运行日志，显示监听、网关连接、发送或 Redis 写入记录。点击日志页的 **一键清除** 可清空当前窗口的日志，后续日志会继续显示。要修改正在使用的参数，先点 **停止服务**。桌面服务使用界面上保存的参数。

桌面端启动时和持续运行期间每 6 小时自动检查 GitHub 稳定版本，界面显示当前是否为最新。发现新版会显示当前和可升级的版本号，可选 **立即升级** 或 **稍后**。选择稍后可继续运行，也可随时通过 **在线升级** 手动检查和安装。确认安装后会下载 `ephemeris-bridge.jar`，核对 GitHub 发布的 SHA-256、文件大小和包内版本，然后重启桌面程序。升级前正在运行的角色会按已保存的配置恢复。应用升级缓存在当前用户配置目录的同级 `updates` 目录，原 EXE 继续作为启动入口。首次从 v1.1.0 迁移时，请手动下载新版。更换 Java 运行时需要下载新的完整 EXE。

应用日志统一使用北京时间，包含日期、毫秒和 `+08:00` 偏移。命令行服务使用启动时指定的 JAR，更新该服务时需替换 JAR 并重启。

其他带图形桌面的系统也可以执行 `java -jar ephemeris-bridge.jar gui`。无参数启动 JAR 同样打开界面。

## 构建与启动

构建 JAR 使用 JDK 17 和 Maven，命令行部署使用 Java 17 或以上。

```sh
mvn clean verify
```

制作 Windows EXE 时，在构建 JAR 后运行 `python3 deploy/build-windows.py`（Python 3.9+、NSIS 3）。脚本下载并校验固定版本的 Temurin Windows x64 JRE，输出 `target/EphemerisBridge-Windows-x64.exe`。

发布新版时，更新 Maven 项目版本，重新构建 JAR 和 Windows EXE。创建同版本号的正式 GitHub Release（如 `v1.2.0`），同时上传 `ephemeris-bridge.jar` 和 `EphemerisBridge-Windows-x64.exe`。桌面程序从最新稳定 Release 的同名 JAR 升级。

使用命令行部署时，将 `target/ephemeris-bridge.jar` 和对应的示例配置复制到各自的部署机器。云端配置厂家的完整取数地址，本地配置实际 Redis 主机、端口、逻辑库和认证。示例中的端口与 Redis 库号都是可调整的默认值。

**云服务器**

```sh
cp config/cloud.example.properties config/cloud.properties
# 编辑 config/cloud.properties，填写 provider.url 等参数
java -jar ephemeris-bridge.jar cloud config/cloud.properties
```

**现场服务器**

```sh
cp config/local.example.properties config/local.properties
# 编辑 config/local.properties，填写本项目的 Redis 配置
java -jar ephemeris-bridge.jar local config/local.properties
```

给硬件配置两路 TCP 目标，一路指向云服务器的公网地址和云程序端口（示例 7120），另一路指向现场独立程序的可达地址和本地端口（默认 5000）。现场使用 4G 公网回连时填写映射到本地监听器的公网地址和端口。各监听端口应分配给对应的独立进程，并在防火墙或专网限制可连接的网关来源。

命令行模式的配置可由同名环境变量覆盖，变量名大写、点改下划线，并加 `EPH_` 前缀，例如 `EPH_PROVIDER_URL`、`EPH_REDIS_PASSWORD`。

### Allystar 星历获取配置

云端通过 HTTP GET 直接从 Allystar 获取 `HD_BDS.hdb`。部署时，在 `cloud.properties` 的 `provider.url` 中填写厂家分配的 `compid` 和 `token`，也可以通过 `EPH_PROVIDER_URL` 设置完整地址。

汇聚分片大小默认 800 字节，可通过 `ephemeris.chunk.size` 或兼容键 `gateway.chunk.bytes` 覆盖。

## 取数、推送与恢复

- 云端默认每 4 小时取数，失败后每 60 秒重试。空响应、非 200、文本类错误响应和超过 65535 字节的数据不会替换上次成功快照。成功快照保存在进程内存，`provider.max.age.seconds` 按厂家数据有效期设置，超过这个时间会停止推送，直至取数成功。
- 网关连接建立并有可用快照后，云端主动下发。数据变化时发送新版，同一版本默认每 60 秒补发，覆盖现场那一路单独断线的情况。每条连接顺序发送自己的整轮快照。
- 本地按连接组包，从偏移 0 开始，只接受总长度一致、偏移连续的分片。中途断开、校验失败或中间缺片，已有 Redis 值继续可用。Redis 写入失败会记日志，下一轮完整补发时再次写入。
- Redis 键固定为 `EPHEMERIS_KEY`，末尾无空格。默认 `redis.format=raw` 存原始字节。若读取端需要 JSON 字符串形式的 Base64，选 `jackson-base64`。SET 不设置 TTL。

## 汇聚帧

多字节字段均为大端。星历下发使用 `ETHE` 外帧和 `HJ 0x0A` 内帧，触发方式为云端主动推送。

| 层 | 按顺序编码的字段 |
| --- | --- |
| ETHE | `ETHE`、内帧长度 u16、设备类型 0xAA、帧类型 0x01、内帧、12 字节路由 ID（发送时均为 0x16）、校验 u8、尾符 M |
| HJ | `HJ`、包序 u8、指令 0x0A、组数 u16、分片组、校验 u8、尾符 E |
| 每组 | 分片数据长度 u16、星历总长度 u16、分片偏移 u16、分片原始数据 |

外帧校验从长度字段累加至路由 ID 的最后一字节，内帧校验从包序累加至最后一个数据字节，均取低 8 位。云端每帧一组，默认每片最多 800 字节。本地支持一帧多组以及 TCP 拆包、粘包。两端都会应答已支持设备类型 0x03、0x06、0xFE 的 ETHE 空心跳。

## Linux 服务

在支持 `LoadCredential` 的 systemd 上，可复用 `deploy/ephemeris-bridge@.service`。在相应机器把 JAR 放到 `/opt/ephemeris-bridge/ephemeris-bridge.jar`，把已经填写的配置放到 `/etc/ephemeris-bridge/cloud.properties` 或 `local.properties`（root 所有、权限 0600），安装模板到 `/etc/systemd/system/`。检查模板中的 Java 路径。

```sh
systemctl daemon-reload
# 云服务器运行
systemctl enable --now ephemeris-bridge@cloud
# 现场服务器运行
systemctl enable --now ephemeris-bridge@local
```

查看 `journalctl -u ephemeris-bridge@cloud` 和 `journalctl -u ephemeris-bridge@local`。云端发送与本地写入日志记录的是同一格式的原始字节数和 SHA-256，可用于现场验收。物理网关需要支持将云端主动下发的完整 ETHE 帧透传至现场连接。
