# Notification To Matrix

Notification To Matrix 是一个 Android 通知转发工具。应用通过系统通知监听服务读取其他应用的通知，提取标题、正文和通知图片，再使用 Matrix Client-Server API 发送到指定房间。

项目中的应用代码、核心库和测试全部使用 Scala 2.13 编写。

## 功能

- 监听 Android 通知，提取标题、短文本和大文本
- 支持直接填写完整房间 ID、房间别名或简短房间名称
- 使用 Matrix Client-Server API v3 发送 `m.text` 消息
- 发送前检查目标房间是否启用端到端加密，加密房间会拒绝发送
- 通知内容相同则去重，同一通知内容更新时发送 Matrix 编辑事件
- 源应用主动取消通知时可发送 Matrix redaction 撤回原消息
- 读取 `Notification.EXTRA_PICTURE` 图片，压缩上传后发送 `m.image` 事件
- 对网络错误、408、429 和 5xx 执行有限次数指数退避重试
- 配置校验、错误提示和运行状态集中显示在设置页
- 使用单线程有界队列发送消息，停止转发后旧队列任务失效
- 提供纯 JVM `core` 模块和 Scala 单元测试

## 环境要求

- Android 8.0 或更高版本，最低 API 26
- Android SDK 35
- JDK 17
- Gradle 8.11.1，仓库已包含 Wrapper
- 可访问的 Matrix Homeserver
- 发送账户的 Matrix Access Token
- 未启用端到端加密的 Matrix 房间

## 快速开始

### 1. 准备 Matrix 账户与房间

为转发任务准备一个 Matrix 账户，并获取该账户的 Access Token。可以在已登录的 Matrix 客户端设置中查看 Access Token，或通过登录接口获取。

目标房间 ID 推荐填写完整形式，例如 `!AbCdEfGh:matrix.example.org`。应用也接受以下格式。

| 输入 | 结果 |
| --- | --- |
| `!AbCdEfGh:matrix.example.org` | 直接使用该房间 ID |
| `AbCdEfGh:matrix.example.org` | 自动补全为 `!AbCdEfGh:matrix.example.org` |
| `AbCdEfGh` | 使用 Home Server 的域名补全房间 ID |
| `#alerts:matrix.example.org` | 先解析房间别名，再发送消息 |

简短房间名称依赖 Matrix Server Name 与 Home Server 域名一致。使用完整房间 ID 最稳妥。

目标房间必须保持未加密状态。应用只发送普通明文事件 `m.room.message`，不会执行 Megolm 加密，也不会向加密房间发送通知内容。

### 2. 构建 Debug APK

```bash
./gradlew :core:test :app:assembleDebug
```

生成文件位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 3. 安装到设备

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 4. 配置应用

1. 打开 Notification To Matrix
2. 填写 Home Server URL，例如 `matrix.example.org` 或 `https://matrix.example.org`
3. 填写 Access Token
4. 填写目标房间 ID 或房间别名
5. 点击“开始转发”
6. 按提示进入系统“通知使用权”页面，允许 Notification To Matrix 读取通知
7. 返回应用后，转发会自动开启

状态区域会显示通知使用权是否已授予，以及转发开关是否开启。

## 工作方式

1. Android 系统绑定 `ForwardService`，并在有新通知时回调 `onNotificationPosted`
2. 服务忽略自身应用通知、分组摘要通知以及没有可用文本的通知
3. `NotificationFormatter` 合并标题和正文，正文优先使用 `EXTRA_BIG_TEXT`
4. 如果通知包含 `EXTRA_PICTURE`，位图进入最多 4 个并发图片槽位，并在工作线程缩放和编码为 JPEG
5. 消息进入单线程、容量 32 的有界队列
6. 工作线程读取当前配置，通过通知 key、配置和转发代次生成隔离的账本键
7. 账本根据内容指纹决定去重、编辑已有 Matrix 事件或发送新事件
8. `MatrixClient` 解析房间别名，检查 `m.room.encryption` 状态
9. 图片通过 `POST /_matrix/media/v3/upload` 上传，消息通过 `PUT /_matrix/client/v3/rooms/{roomId}/send/m.room.message/{txnId}` 发送
10. 网络错误和临时服务端错误使用固定 `txnId` 重试，避免重复发送消息

同一通知的内容没有变化时会直接跳过。内容发生变化时，服务使用 `m.replace` 关系编辑第一次转发的事件。源应用主动取消通知时，服务发送 `PUT /_matrix/client/v3/rooms/{roomId}/redact/{eventId}/{txnId}`。

账本保存在应用私有 SharedPreferences 中，记录内容 SHA-256 指纹、Matrix `event_id` 和更新时间，不保存通知原文。记录按 Home Server、Access Token、房间和转发代次隔离，默认保留 24 小时，最多保存 512 条。

图片转发只处理通知自带的 `Bitmap`。图片最长边缩放到 1600 像素以内，JPEG 压缩目标不超过 5 MB。图片上传失败时，如果通知正文非空，会回退为文本消息。

自动重试最多执行 3 次请求，延迟为 500 毫秒和 1000 毫秒。401、403、404、413 等客户端错误不会重试。

房间加密状态检查采用失败即拒绝策略。接口返回 404 时视为未加密房间，返回 200 时视为加密房间并拒绝发送，网络错误或其他状态码都会中止本次发送。

## 权限与安全

应用自身的 `AndroidManifest.xml` 只声明 `INTERNET` 权限。读取通知需要用户在系统设置中手动授予“通知使用权”，该权限无法通过普通运行时权限弹窗授予。

应用不会申请前台服务、存储、通讯录或通知发布权限。

Access Token 保存在应用私有的 SharedPreferences 中，应用已从备份规则中排除 SharedPreferences，避免令牌进入云备份或设备迁移。SharedPreferences 本身未做额外加密，建议使用专用转发账户的令牌，并在不再使用后撤销。

应用只记录转发状态和错误摘要，不把通知正文或 Access Token 写入日志。去重与编辑账本仅保存内容哈希、Matrix 事件 ID 和时间戳。

设置页提供“源应用移除通知时撤回消息”开关，默认开启。只有 `REASON_APP_CANCEL` 和 `REASON_APP_CANCEL_ALL` 会触发撤回，用户点击通知、划掉通知或执行“全部清除”不会触发 Matrix redaction。这些用户操作会清理本地账本映射，避免应用复用通知 key 时把新消息误编辑成旧消息。

应用收到应用层取消回调后会等待 500 毫秒并检查该通知是否仍然存在。源应用立即重新发布同一通知时，服务把它视为通知更新并发起编辑，避免误撤回。

Matrix redaction 会从房间时间线隐藏消息，但无法保证服务端、客户端缓存或已下载的图片副本同时被删除。

## 构建与测试

```bash
# 运行 core 模块的 Scala 单元测试
./gradlew :core:test

# 构建 Debug APK
./gradlew :app:assembleDebug

# 运行 Android Lint
./gradlew :app:lintDebug
```

单元测试覆盖以下纯逻辑。

- Home Server 和房间输入校验
- JSON 转义、解析和顶层字段读取
- 通知标题与正文格式化
- 房间别名解析请求
- 房间加密状态检查
- Matrix API 请求路径、请求头和消息体
- 图片上传、`m.image` 事件和上传失败回退
- `m.replace` 编辑事件和 redaction 请求
- 去重、过期淘汰、账本隔离与内容指纹
- 网络错误、408、429 和 5xx 的重试与停止条件
- 常见 HTTP 错误映射

`app/lint-baseline.xml` 记录了 Scala Android 插件与 Android Lint 的已知静态分析盲区，主要涉及清单类引用和资源引用误报。新增构建或资源问题时仍应优先修复，更新基线前需要检查差异。

## 项目结构

```text
.
├── app/
│   ├── build.gradle
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── scala/science/misaka4e21/notificationToMatrix/
│       │   ├── ForwardPreferences.scala
│       │   ├── ForwardService.scala
│       │   ├── MatrixSender.scala
│       │   ├── NotificationImageEncoder.scala
│       │   └── SettingsActivity.scala
│       └── res/
├── core/
│   ├── build.gradle
│   └── src/
│       ├── main/scala/science/misaka4e21/notificationToMatrix/core/
│       │   ├── Hashing.scala
│       │   ├── JsonSupport.scala
│       │   ├── MatrixClient.scala
│       │   ├── MatrixConfig.scala
│       │   ├── MatrixTransport.scala
│       │   ├── NotificationFormatter.scala
│       │   ├── NotificationLedger.scala
│       │   ├── OutgoingContent.scala
│       │   ├── RetryPolicy.scala
│       │   └── UrlConnectionMatrixTransport.scala
│       └── test/scala/science/misaka4e21/notificationToMatrix/core/
└── gradle/
```

`core` 是纯 JVM Scala 模块，不依赖 Android API。`app` 模块包含 Android 组件、资源配置和通知监听服务。

## 限制

- 不支持端到端加密房间
- 图片仅支持通知通过 `Notification.EXTRA_PICTURE` 提供的位图，适用于 `BigPictureStyle` 等通知
- 不转发音频、任意文件附件或通知操作按钮
- 撤回只覆盖源应用主动取消通知的情况，用户点击、划掉和全部清除不会触发撤回
- 编辑和撤回依赖本地 24 小时账本，超出保留时间、被淘汰、配置或令牌变更后无法关联原消息
- 自动重试只处理网络错误、408、429 和 5xx，不会解析 `Retry-After` 响应头
- 图片上传失败且通知正文为空时，该通知不会转发
- 依赖系统管理通知监听服务的绑定与重连，部分厂商的省电策略可能延迟重连
- 收到通知后立即读取当前配置，修改配置后新通知会使用新配置

## 故障排查

### 点击开始后没有出现转发

确认系统“通知使用权”中已经启用 Notification To Matrix。返回应用后，状态区域应显示“通知使用权：已授予”。如果状态仍为未授予，重新点击“开始转发”并授予权限。

### 无法验证房间加密状态

检查 Home Server URL、网络连接和 Access Token。该错误表示应用无法确认房间是否加密，为了避免把通知发送到加密房间，本次消息不会发送。

### HTTP 401

Access Token 无效或已过期。重新生成令牌并更新设置。

### HTTP 403

发送账户没有访问或发送消息到目标房间的权限。确认账户已加入房间，并检查房间发消息权限。

### HTTP 404

房间 ID 或别名不存在，或者 Access Token 所属账户看不到该房间。优先改用完整房间 ID。

### HTTP 429

Homeserver 触发了限流。应用会进行有限次数重试，仍然失败时稍后再试或降低通知来源数量。

### 图片没有出现在 Matrix 房间中

只有提供 `EXTRA_PICTURE` 的通知才会发送图片。图片最长边会缩放到 1600 像素以内，JPEG 压缩后需要不超过 5 MB。上传失败时，如果通知包含标题或正文，会改为发送文本消息。

### 通知更新没有变成编辑事件

确认通知使用相同的通知 key，并且仍在 24 小时账本窗口内。更改 Home Server、Access Token、目标房间或重新开始转发后，旧账本不会与新配置关联，下一条通知会作为新消息发送。

### 源应用取消通知后没有撤回

确认设置页中的“源应用移除通知时撤回消息”已开启。只有源应用主动取消通知会触发撤回，手动点击、划掉通知或全部清除都不会触发。撤回也需要对应 Matrix 房间的发消息权限和 redaction 权限。

如果源应用取消通知后又在 500 毫秒内重新发布同一通知，应用会按通知更新处理并编辑原消息。

### Home Server URL 校验失败

应用只允许 HTTPS 地址，并拒绝带有用户名密码、查询参数、片段或相对路径段的地址。填写 `matrix.example.org`、`https://matrix.example.org` 或带合法路径前缀的 HTTPS 地址。
