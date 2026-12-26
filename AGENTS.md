# AGENTS.md

本文件面向在本仓库中工作的编码代理和贡献者。

## 项目目标

Notification To Matrix 是一个 Android 应用，用于监听设备通知并通过 Matrix Client-Server API 将通知文本或图片发送到指定房间。

## 技术栈与语言约束

- 应用代码、核心库代码和测试代码必须使用 Scala 2.13
- 不得新增 Kotlin 或 Java 源文件
- Gradle 构建脚本使用 Groovy DSL
- Android 界面使用 XML 资源
- `app` 模块使用 `com.soundcorset.scala-android` 插件
- `core` 模块使用 Gradle 内置 `scala` 插件
- 最低 Android API 为 26，编译与目标 API 为 35

除非用户明确提出新需求，不要重新引入 Kotlin 插件、Ktor、Trixnity 或 Kotlin 协程依赖。

## 模块边界

### `core`

`core` 是纯 JVM Scala 模块，只能依赖 JDK 和 Scala 标准库。不要在 `core` 中引用 Android API。

主要职责包括：

- 解析和校验 Matrix 配置
- 构造 Matrix HTTP 请求
- 实现 HTTPS 传输
- 解析房间别名和加密状态
- 格式化通知文本
- 生成图片消息和编辑事件
- 管理去重、编辑和撤回账本
- 执行幂等请求重试
- 提供可测试的纯逻辑

### `app`

`app` 依赖 `core`，负责 Android 组件与界面。

主要文件：

- `ForwardService.scala` 接收通知并提交到工作队列
- `ForwardPreferences.scala` 读写偏好设置和转发开关
- `MatrixSender.scala` 为服务提供 Matrix 发送入口
- `NotificationImageEncoder.scala` 负责缩放和压缩通知位图
- `SettingsActivity.scala` 配置界面、状态展示和通知使用权引导

`core` 不得反向依赖 `app`。

## 行为约定

### 通知监听

`ForwardService` 继承 `NotificationListenerService`，由 Android 系统绑定和重连。不要把它改回通过 `startService` 或 `startForegroundService` 手动启动的前台服务。

服务应继续满足以下行为：

- 忽略当前应用自己的通知，避免反馈循环
- 忽略 `FLAG_GROUP_SUMMARY` 通知
- 忽略标题和正文均为空的通知
- 正文优先使用 `Notification.EXTRA_BIG_TEXT`
- 使用有界队列，避免通知洪峰导致内存无限增长
- 停止转发后丢弃尚未执行或属于旧配置版本的排队任务
- 使用最多 4 个图片槽位限制排队位图占用的内存
- 内容指纹相同则跳过重复通知
- 同一通知 key 的内容变化使用 Matrix `m.replace` 编辑事件
- 只有 `REASON_APP_CANCEL` 和 `REASON_APP_CANCEL_ALL` 可以触发 redaction
- 用户点击、划掉通知和全部清除不得触发撤回
- 用户点击、划掉通知、全部清除以及关闭自动撤回时要清理对应账本映射，避免通知 key 复用时误编辑旧事件

### Matrix 请求

- 只允许 HTTPS
- 客户端接口使用 `/_matrix/client/v3`，媒体上传使用 `/_matrix/media/v3`
- 房间别名通过 `GET /directory/room/{roomAlias}` 解析
- 发送通过 `PUT /rooms/{roomId}/send/m.room.message/{txnId}` 完成
- 发送前检查 `/rooms/{roomId}/state/m.room.encryption`
- 房间加密状态检查必须采用失败即拒绝策略
- 加密房间、无法确认加密状态的房间以及非 HTTPS 地址都不得发送消息
- 图片通过 `POST /_matrix/media/v3/upload` 上传后发送 `m.image`
- 图片上传失败且存在正文时，可以回退为文本消息
- 编辑事件使用 `m.relates_to` 和 `m.new_content`
- 撤回通过 `PUT /rooms/{roomId}/redact/{eventId}/{txnId}` 完成
- 网络错误、408、429 和 5xx 可以重试，重试发送时必须复用同一个 `txnId`
- 401、403、404、413 等客户端错误不得重试
- 错误返回使用 `Either[String, Unit]` 或 `Either[String, T]`，不要通过异常把用户输入或网络错误传播到界面

### 安全与隐私

- 不得在日志中记录 Access Token、通知正文或完整请求体
- 不得关闭 Android 备份排除规则
- 不得加入明文 HTTP 支持
- 不得把 Access Token 写入资源文件、测试夹具或仓库
- 保持 `android:allowBackup` 对应的 SharedPreferences 排除规则有效
- 修改通知内容处理逻辑时，避免把敏感通知内容扩散到日志、崩溃信息或外部存储
- 账本只能持久化内容 SHA-256 指纹、Matrix 事件 ID 和更新时间，不得持久化通知原文
- 账本键必须包含配置和转发代次，防止配置切换后编辑或撤回错误房间中的事件
- 账本保留时间 24 小时，最多 512 条，新增持久化状态时遵守同等界限

### Android 兼容性

- 代码需兼容 API 26
- 不要使用 Android API 26 不存在的 JDK 方法，例如 `InputStream.readAllBytes`
- 使用标准 Android 资源与 `androidx.core`、`androidx.appcompat`、`androidx.preference` 接口
- 新增界面文案时同步更新 `res/values/strings.xml` 和 `res/values-zh-rCN/strings.xml`
- 偏好设置 key 与 `root_preferences.xml`、`ForwardPreferences.scala` 保持一致

## 构建与验证

使用 JDK 17 运行以下命令。

```bash
./gradlew :core:test
./gradlew :app:assembleDebug
./gradlew :app:lintDebug
```

修改 `core` 逻辑时，应在 `core/src/test/scala` 中添加或更新 Scala 单元测试。测试使用 JUnit 4，能够直接在 JVM 上运行。

修改 Android 组件后，至少执行 `:app:assembleDebug`。条件允许时执行 `:app:lintDebug`，并在真机或模拟器上验证通知使用权授予、开始转发和停止转发的完整流程。

`app/lint-baseline.xml` 用于记录 Scala Android 插件导致 Lint 无法识别 Scala 类和资源引用的既有误报。不要用它掩盖新的真实问题。只有确认基线差异全部属于同类误报时，才运行 `:app:updateLintBaseline` 更新基线。

## 修改检查清单

- 代码与测试保持 Scala 实现
- `core` 不引入 Android 依赖
- 新逻辑具备单元测试或明确的设备验证步骤
- 加密房间检查保持失败即拒绝
- 日志不包含令牌和通知正文
- 房间输入、Home Server URL 和 HTTP 错误的提示可理解
- 去重、编辑、撤回、图片和重试行为有对应单元测试
- 中英文资源同步更新
- 完成对应 Gradle 验证命令

## 已知限制

- 不支持端到端加密房间
- 图片仅支持 `Notification.EXTRA_PICTURE` 位图，最长边 1600 像素，JPEG 不超过 5 MB
- 不转发音频、任意文件附件或通知按钮
- 撤回仅处理源应用主动取消通知，用户交互不会触发
- 编辑和撤回依赖 24 小时本地账本，失效后按新消息处理
- 重试不会解析 `Retry-After` 响应头
- 应用依赖系统通知监听服务，不提供常驻前台通知
