# GreenMap

GreenMap 是 [BlueMap](https://github.com/BlueMap-Minecraft/BlueMap) 的 Fabric 分支。它保留 BlueMap 的模组 ID、配置目录、命令、标记、远景图和网页交互，近景改用按区块组织的紧凑表面数据。格式和复测步骤见 [GMC v1](docs/surface-tiles.md)。

| 分支 | Minecraft | 运行环境 |
| --- | --- | --- |
| `master` | 26.4 | Java 25、Fabric Loader 0.20.1 或以上、对应版本 Fabric API |
| `mc-1.21.1` | 1.21.1 | Java 21、Fabric Loader 0.17.2 或以上、对应版本 Fabric API |

## 从 BlueMap 切换

停服后把 `mods` 中的 BlueMap JAR 换成对应版本的 GreenMap JAR，保留原配置和世界存档，再按原方式启动。两者共用 `bluemap` 模组 ID，只放一个。无新增运行时配置。首次安装仍按 BlueMap 的原版资源下载授权流程操作。模组不会内置 Minecraft 客户端或原版材质。

启动时，启用了网页生成的实例会更新网页资源，并把旧入口备份为 `index.html.before-greenmap`。独立部署在其他机器上的静态站点需要同步新网页。新渲染记录会触发后台重建，未完成的区域可能暂时没有近景。原世界不受影响。文件存储在新切片成功写入后清除对应的旧网格文件，数据库存储覆盖同坐标记录。回退到上游版本前，请恢复原网页和地图缓存备份，或用上游重新生成。

## 构建

克隆时使用 `git clone --recursive https://github.com/water2004/GreenMap.git`，或在已有仓库运行 `git submodule update --init --recursive`。使用对应 JDK 和 Node.js 24。

```sh
./gradlew spotlessCheck test :fabric:release
node --test common/webapp/test/surface.test.mjs
```

安装包在 `build/release/`。单独导出网站可运行 `./gradlew :common:release`。

## 致谢与许可

项目基于 BlueMap，保留原作者及贡献者的 MIT 许可。详见 [许可证](LICENSE) 和 [上游文档](https://bluemap.bluecolored.de/wiki/)。
