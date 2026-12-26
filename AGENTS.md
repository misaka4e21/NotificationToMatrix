# AGENTS.md

本文件面向在本仓库中工作的编码代理和贡献者。

## 项目目标

Notification To Matrix 是一个 Android 应用，用于监听设备通知并通过 Matrix Client-Server API 将通知文本发送到指定房间。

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
- 提供可测试的纯逻辑

### `app`

`app` 依赖 `core`，负责 Android 组件与界面。

主要文件：

- `ForwardService.scala` 接收通知并提交到工作队列
- `ForwardPreferences.scala` 读写偏好设置和转发开关
- `MatrixSender.scala` 为服务提供 Matrix 发送入口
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

### Matrix 请求

- 只允许 HTTPS
- 统一使用 `/_matrix/client/v3` 接口
- 房间别名通过 `GET /directory/room/{roomAlias}` 解析
- 发送通过 `PUT /rooms/{roomId}/send/m.room.message/{txnId}` 完成
- 发送前检查 `/rooms/{roomId}/state/m.room.encryption`
- 房间加密状态检查必须采用失败即拒绝策略
- 加密房间、无法确认加密状态的房间以及非 HTTPS 地址都不得发送消息
- 错误返回使用 `Either[String, Unit]` 或 `Either[String, T]`，不要通过异常把用户输入或网络错误传播到界面

### 安全与隐私

- 不得在日志中记录 Access Token、通知正文或完整请求体
- 不得关闭 Android 备份排除规则
- 不得加入明文 HTTP 支持
- 不得把 Access Token 写入资源文件、测试夹具或仓库
- 保持 `android:allowBackup` 对应的 SharedPreferences 排除规则有效
- 修改通知内容处理逻辑时，避免把敏感通知内容扩散到日志、崩溃信息或外部存储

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
- 中英文资源同步更新
- 完成对应 Gradle 验证命令

## 已知限制

- 不支持端到端加密房间
- 不转发媒体、文件、通知按钮或操作
- 不对通知撤回、编辑或重复消息做处理
- 429 限流和网络错误不会自动重试
- 应用依赖系统通知监听服务，不提供常驻前台通知
