# GreenMap

GreenMap 是 [BlueMap](https://github.com/BlueMap-Minecraft/BlueMap) 的 Fabric 分支。它保留 BlueMap 的模组 ID、配置目录、命令、标记、远景图和网页交互，近景改用按区块组织的紧凑表面数据。每个方块通过编号引用地图共享模型，区块切片里没有顶点和 UV。格式和复测步骤见 [GMC v1](docs/surface-tiles.md)。

| 分支 | Minecraft | 运行环境 |
| --- | --- | --- |
| `master` | 26.4 | Java 25、Fabric Loader 0.20.1 或以上、对应版本 Fabric API |
| `mc-1.21.1` | 1.21.1 | Java 21、Fabric Loader 0.17.2 或以上、对应版本 Fabric API |

## 从 BlueMap 切换

停服后把 `mods` 中的 BlueMap JAR 换成对应版本的 GreenMap JAR，保留原配置和世界存档，再按原方式启动。两者共用 `bluemap` 模组 ID，只放一个。无新增运行时配置。首次安装仍按 BlueMap 的原版资源下载授权流程操作。模组不会内置 Minecraft 客户端或原版材质。

GreenMap 直接读写 `config/bluemap/` 下的同一套配置。地图、网页、渲染状态、资源和日志单独保存。默认数据目录是 `greenmap/`，网页在 `greenmap/web/`，地图在 `greenmap/web/maps/`。程序不会查找、导入、覆盖或清理 BlueMap 的地图缓存。首次运行从世界存档重新生成，未完成的区域可能暂时没有近景。旧缓存是否保留由你决定。

自定义数据目录和站点会在各自配置的目录下使用 `greenmap/` 子目录，并保留原来的相对层级。标准路径中的 `bluemap/` 目录映射到同级的 `greenmap/`。SQL 使用带 `greenmap_` 前缀的独立表名，超出 32 字符时缩短并加摘要。内置服务器沿用原来的地址和端口。独立部署的静态站点需使用新的网页目录，SQL 桥接脚本需使用独立表名。

使用原版资源时，原有下载授权选项仍然生效。若原配置关闭了下载并手动安装资源，请将对应客户端资源放在 GreenMap 数据目录下的 `minecraft-client-<版本>.jar`。

## 构建

克隆时使用 `git clone --recursive https://github.com/water2004/GreenMap.git`，或在已有仓库运行 `git submodule update --init --recursive`。使用对应 JDK 和 Node.js 24。

```sh
./gradlew spotlessCheck test :fabric:release
node --test common/webapp/test/surface.test.mjs
```

安装包在 `build/release/`。单独导出网站可运行 `./gradlew :common:release`。

## 致谢与许可

项目基于 BlueMap，保留原作者及贡献者的 MIT 许可。详见 [许可证](LICENSE) 和 [上游文档](https://bluemap.bluecolored.de/wiki/)。
