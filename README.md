# ChainClash

支持**链式代理**的安卓 Clash 客户端。基于 [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)（CMFA，mihomo 内核）修改，GPL-3.0 开源。

流量路径：**本机 → 入口 → 出口 → 目标**。入口负责连通（可以是机场节点或自动测速策略组），出口决定最终 IP（可以是另一个节点，或手动填写的 socks5/http 落地，如家宽静态 IP）。

## 功能

- CMFA 全部功能：订阅导入、规则分流、TUN 模式、策略组、延迟测试等
- **链式代理页**（设置 → 链式代理）：中文界面，选入口（节点或策略组）、选出口（配置内节点，或手动填写 socks5/http 落地，含用户名/密码）
- 基于 mihomo 内核原生 `dialer-proxy` 实现（旧版 `relay` 组已被内核移除）
- 自动生成带 `dialer-proxy` 的克隆出口节点和「⛓ 链式出口」策略组，并把该组加入各 select 策略组（防环路：入口组本身及其能选到的组除外）
- 不改写订阅原文件：派生配置 `config.chain.yaml` 生成在原 profile 目录内，proxy-providers 相对路径不变；订阅更新后下次加载自动重新生成
- 入口=出口、入口组包含出口等环路情形在保存时中文报错拦截
- 独立包名 `io.github.wukr110510.chainclash`，与官方 Clash Meta 共存

## 使用方法

1. 在「配置」页导入订阅并启用
2. 设置 → 链式代理：打开开关，选入口和出口（或手动填写落地），保存并应用
3. 若 VPN 正在运行会自动重载配置；然后去「代理」页，把主策略组切到「⛓ 链式出口」
4. 关闭链式代理后配置自动恢复原样

注意：通过 `proxy-providers` 引入的节点不在配置的 `proxies` 列表里，不能直接选作出口；这类场景请把 provider 所在策略组选作入口、出口用手动落地，或把出口节点写进订阅的 `proxies`。

手动出口的用户名/密码只保存在本机应用私有存储中，并已排除在系统备份之外，不会上传。

## 下载

见 [Releases](https://github.com/wukr110510/chainclash-android/releases)：`ChainClash-1.0.0-arm64.apk`（arm64-v8a，Android 5.0+，推荐 7.0+），附 `SHA256SUMS` 校验。

## 构建

需要 JDK 21、Android SDK/NDK、CMake、Go（上游使用 MetaCubeX 的 Go 构建，见 `.github/workflows/build.yaml`）。

```bash
git submodule update --init --recursive
./gradlew :service:testMetaDebugUnitTest -Pchainclash.arm64Only=true   # 链式配置变换单测
./gradlew app:assembleMetaRelease -Pchainclash.arm64Only=true          # arm64 release APK
```

签名：在仓库根目录放 `signing.properties`（已被 .gitignore 忽略，不要提交）：

```properties
keystore.file=release.p12
keystore.type=PKCS12
keystore.password=<你的密码>
key.alias=<你的别名>
key.password=<你的密码>
```

没有 `signing.properties` 时 release 构建使用 debug 签名。CI 从仓库 Actions secrets 还原签名配置。

## 与上游的关系

本仓库是 MetaCubeX/ClashMetaForAndroid 的 fork，上游版本基线 v2.11.39。ChainClash 的改动：链式代理页与派生配置注入、应用名/包名/版本、构建 workflow、签名方式。内核为 mihomo（子模块 `core/src/foss/golang/clash`）。

## 许可证

GPL-3.0，见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)。本项目不提供任何代理服务器、节点或订阅服务。
