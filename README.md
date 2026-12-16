# QQBot

> A Kotlin framework for building QQ bots on the QQ Open Platform Webhook API.

![Kotlin](https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=Kotlin&logoColor=white)
![Ktor](https://img.shields.io/badge/Ktor-3.6.0-087CFA)
![JDK](https://img.shields.io/badge/JDK-21%2B-orange)
![License](https://img.shields.io/badge/License-Apache--2.0-blue)

基于 QQ 开放平台 [Webhook 接入模式](https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/event-emit/webhook.html)的开源机器人框架。验签、去重、事件总线、OpenAPI 客户端与定时任务全部内置，你只需要写事件处理器。

## 特性

| 能力 | 说明 |
|------|------|
| Webhook 接收 | `POST /qq/webhook`，op 分流（13=URL 校验 / 0=事件推送），路径可配置 |
| Ed25519 验签 | 官方 AppSecret→seed 算法 + 时间戳新鲜度校验（±5min 防重放） |
| 事件去重 | LRU + TTL，平台重推幂等 |
| 事件总线 | `Channel`（1024）+ 串行消费者；队列满回 503 由平台重推，不丢消息 |
| 强类型事件 | `GroupAtMessage` / `GroupMessage` / `GroupAddRobot` / `C2cMessage`，未知事件 `UnknownEvent` 兜底 |
| OpenAPI 客户端 | token 自动管理（7200s，提前刷新）；官方错误码全量枚举 + 分类判断 |
| 调度抽象 | `BotScheduler` 接口，内置协程实现（cron 表达式）；Quartz 适配见 sample-app |

## 模块

| 模块 | 说明 |
|------|------|
| `core`（`cn.floriax.qqbot:core`） | 框架发布物：webhook 接收、验签、事件总线、OpenAPI 客户端、调度抽象 |
| `sample-app` | 示例机器人（群 @ / 单聊 / 图片回复 / 定时推送），同时是官方使用示例 |

## 快速开始

### 环境要求

- JDK 21+
- 一个 QQ 开放平台机器人（Webhook 接入模式），拿到 `AppID` / `AppSecret`

### 1. 引入依赖

> `0.1.0-SNAPSHOT` 尚未发布到 Maven Central，发布前推荐以复合构建引入：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement { repositories { mavenCentral() } }

includeBuild("qqbot") {
    dependencySubstitution {
        substitute(module("cn.floriax.qqbot:core")).using(project(":core"))
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("cn.floriax.qqbot:core")
    implementation("io.ktor:ktor-server-netty:3.6.0")
}
```

### 2. 最小可运行示例

```kotlin
import cn.floriax.qqbot.qqBot
import cn.floriax.qqbot.events.GroupAtMessage
import cn.floriax.qqbot.events.C2cMessage
import cn.floriax.qqbot.reply

fun main() {
    embeddedServer(Netty, port = 8080) {
        qqBot {
            appId = System.getenv("QQ_APP_ID")       // 或 application.yaml 的 qq.bot.app-id
            appSecret = System.getenv("QQ_APP_SECRET")

            on<GroupAtMessage> {                   // 群 @ 消息
                reply("收到: ${content.trim()}")
            }
            on<C2cMessage> {                       // 单聊
                reply("你好！")
            }
        }
    }.start(wait = true)
}
```

也可以直接跑示例项目：

```bash
./gradlew :sample-app:run
```

### 3. 凭据

优先级：DSL > `application.yaml`（`qq.bot.*`）> 环境变量（`QQ_APP_ID` / `QQ_APP_SECRET`）。

| DSL 属性 | 默认值 | 说明 |
|----------|--------|------|
| `appId` / `appSecret` | — | 平台凭据，缺失时按上面的优先级回退 |
| `webhookPath` | `/qq/webhook` | webhook 接收路径，与管理端配置保持一致 |
| `skipSignatureVerify` | `false` | 跳过验签，仅本地调试用，生产务必开启验签 |
| `scheduler` | 协程实现 | 调度器覆盖，如 Quartz 适配（见 sample-app） |

## 事件处理

| 事件 | 平台事件 | 字段要点 |
|------|----------|----------|
| `GroupAtMessage` | `GROUP_AT_MESSAGE_CREATE` | 群内 @ 机器人的消息 |
| `GroupMessage` | `GROUP_MESSAGE_CREATE` | 群内所有消息；需自行判断 `mentionedBot` 再回复 |
| `GroupAddRobot` | `GROUP_ADD_ROBOT` | 机器人被拉入群，`operatorId` 为操作者 |
| `C2cMessage` | `C2C_MESSAGE_CREATE` | 单聊消息 |
| `UnknownEvent` | 其他 | 保留原始 `type` 与 `data`，便于排查与适配 |

```kotlin
on<GroupMessage> {
    // GROUP_MESSAGE_CREATE 会推送群内所有消息，只响应 @ 机器人的
    if (mentionedBot) reply("收到: ${content.trim()}")
}
```

处理器内还可以直接回图（先上传再以富媒体消息被动回复）：

```kotlin
on<GroupAtMessage> {
    replyImage(image = bytes, fileName = "cat.png")
}
```

## 主动消息与定时任务

```kotlin
val bot = application.qqBot()   // 或 qqBot { } 的返回值
bot.scheduler.schedule("0 0 9 * * ?", "daily") {
    bot.client.sendC2C(openId = "...", content = "早安", msgSeq = 1u)
}
```

`QqBotClient` 覆盖主动/被动场景：群与单聊的发送与回复（`sendGroupMessage` / `sendC2C` / `replyGroupMessage` / `replyC2CMessage`）、图片上传（`uploadGroupImage` / `uploadC2CImage`）与富媒体回复。

## 错误处理

```kotlin
on<GroupAtMessage> {
    try {
        reply("hi")
    } catch (e: QqApiException) {
        when {
            e.errorCode.isMsgExpired ->       {}  // 被动回复过期（群聊 5 分钟时效）
            e.errorCode.isRateLimited ->      {}  // 限频，退避重试
            e.errorCode.isRetryable ->        {}  // 官方标注可重试一次的系统错误
            e.errorCode.isPermissionDenied -> {}  // 提示用户授权
        }
    }
}
```

## 部署（Docker + 宿主机 Caddy）

```bash
docker build -t qqbot .
docker run -d -p 8080:8080 -e QQ_APP_ID=xxx -e QQ_APP_SECRET=xxx -v ./data:/app/data qqbot
```

宿主机 Caddy（TLS 自动管理）：

```
bot.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

开放平台管理端配置回调地址为 `https://bot.example.com/qq/webhook`，平台会发送 op=13 校验请求，框架自动应答。

## 本地开发

```
.
├─ core/          # 框架（发布物）
└─ sample-app/    # 示例机器人
```

```bash
./gradlew build            # 全量构建 + 测试 + detekt
./gradlew :sample-app:run  # 本地运行（需配 cloudflared 隧道联调回调）
```

## License

[Apache-2.0](LICENSE)
