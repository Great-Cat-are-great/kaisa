# 凯撒加密（Kaisa Encryption）

> **这是一个刻意不安全的程序**，不得用于保护任何真实数据。任何拿到 `.kaisa` 文件的人都能迅速还原内容，这是设计目标，不是漏洞。

安卓端演示软件，发行方：元老院。把古典替换密码放进现代文件处理流程：任意文件切成等长分片、逐片移位、按自定义 `KSA1` 容器组装成 `.kaisa` 归档；包内固定写入一段已知明文校验块，任何人无需密钥即可穷举 25 种移位并还原全文。

**许可范围**：本分支/本目录的内容按 [LICENSE](LICENSE) 所列条款授权。若本仓库同时承载其他分支、目录或内容，它们不在此授权范围内，不受本许可约束。

## 特性

- 25 种移位密钥空间，逐字节模 256 移位，无任何填充或链式混合
- 1 MiB 分片流式读写，内存占用与文件大小无关（3 GiB 实测堆峰值约 17 MiB）
- 自定义 `KSA1` 容器：128 字节文件头 + 名字段 + 分片记录 + 48 字节包尾，仅封装、压缩率恒为 0%
- 四层校验：头部 CRC32、逐片 CRC32、文件名 SHA-256、全文 SHA-256
- 包内 32 字节已知明文校验块，解密端打开文件即反推出移位量
- 输出包名脱敏为 `KSA-<12 位十六进制>.kaisa`，原文件名以密文存于包内
- 零第三方依赖：不使用 androidx、不引入网络与统计 SDK，无 INTERNET 权限，未使用 WebView

## 构建

要求 JDK 17、Android SDK（platforms;android-34、build-tools;34.0.0）、Gradle 8.7、Android Gradle Plugin 8.5.2。

1. 在工程根目录创建 `local.properties`，写入本机 SDK 路径，例如 `sdk.dir=/home/you/Android/Sdk`（Windows 用 `sdk.dir=C:/Android/Sdk`）。
2. 执行 `gradle assembleDebug` 或 `gradle assembleRelease`。
3. 若工程路径含中文，`gradle.properties` 中的 `android.overridePathCheck=true` 必须保留，否则 AGP 会拒绝构建。

发布签名不入库。需要签名的 release 包时，自行生成密钥并创建 `keystore.properties`（参考 `keystore.properties.example`），`*.jks` 与 `keystore.properties` 已被 `.gitignore` 排除。缺少该文件时 `assembleRelease` 产出未签名包，不影响编译。

## 目录

```
app/src/main/java/org/yuanlaoyuan/kaisa/
├── MainActivity.java      界面与文件选择
├── KaisaService.java      前台服务，承载加解密任务
├── JobCenter.java         进程内任务状态
├── Fmt.java               数值格式化
└── core/                  纯 Java 算法层，可脱离安卓单独测试
    ├── Caesar.java
    ├── KaisaFormat.java
    ├── KaisaHeader.java
    ├── KaisaPacker.java
    ├── KaisaUnpacker.java
    ├── KaisaException.java
    └── IoUtil.java
```

`core` 包不依赖任何 Android 类，可直接编译进 JVM 测试台。

## 归档格式

见 [docs/FORMAT.md](docs/FORMAT.md)。摘要：`KSA1` 魔数、128 字节头、16 字节分片记录头、`KSE1` 包尾；格式开销恒为 `178 + 文件名字节数 + 16 × 分片数` 字节。

另有一份纯娱乐的整活文案 [docs/PROMO.md](docs/PROMO.md)，用广告语气写足了这款“高端加密”的排场，每句后面挂着它的律师小字。请勿把它当作性能或安全说明引用。

## 安全性

- 密钥空间仅 25 种，熵约 4.64 比特；
- 包内自带已知明文，一次 32 字节比对即可确定移位，平均 13 次、最多 25 次；
- 即使移除校验块，纯文本可用频率分析、二进制可用已知文件头破解。

结论：本程序的“加密”只改变字节布局，不提供任何机密性。请勿用于隐私、商业或任何需要保密的数据。详见 [SECURITY.md](SECURITY.md)。

## 许可证

MIT，见 [LICENSE](LICENSE)。著作权人：元老院（YuanLaoYuan）。

## 贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md)。请注意：把程序改“安全”（例如换成 AES-GCM）不属于本项目的目标，这类改动会被拒绝；本项目要保留的是“可被一眼看穿的古典密码”。
