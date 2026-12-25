# kura-iot

基于 Eclipse Kura 和 Vert.x 的物联网边缘网关扩展项目，采用 Java、OSGi 和 Maven 多模块构建，提供公共组件及设备接入、数据处理相关应用模块。

项目仓库：[spnettec/kura-iot](https://github.com/spnettec/kura-iot)。

## 构建准备

- 使用 JDK 21，并将 `JAVA_HOME` 指向该 JDK。
- 安装 Maven。
- 将配套 Kura 构建支持、API、运行时库及匹配的 PLC4X 依赖安装到同一个 Maven 本地缓存。具体版本以各模块的 `pom.xml` 为准。
- 根项目依赖 `org.eclipse.kura:kura-build-parent:6.0.0-SNAPSHOT`；构建前需准备好该父 POM 及其依赖。

## 获取与构建

```bash
git clone https://github.com/spnettec/kura-iot.git
cd kura-iot
mvn -Dmaven.repo.local="$HOME/.m2/repository" clean install -DskipTests --fail-at-end
```

构建产物位于各模块的 `target/` 目录，包括 OSGi bundle；配置了部署包插件的模块还会生成 `.dp` 部署包。

在依赖和对应测试环境准备好后，可运行：

```bash
mvn -Dmaven.repo.local="$HOME/.m2/repository" test -DskipTests=false --fail-at-end
```

现有源码包名、模块目录和 Maven 坐标保持不变；构建单个模块时，请使用该模块在源码中的实际路径。

## H2 MVStore 驱动的数据文件

新建驱动时保留“数据库文件”默认值 `${kura.data}/tagdata` 即可。驱动在打开数据库时从 Kura 的 `SystemService` 读取数据目录。Docker 默认使用 `/var/lib/kura/data/tagdata`，设置 `PERSISTENT_DIR=/var/lib/kura/site` 后使用 `/var/lib/kura/site/data/tagdata`。

| 实例中的 `file` | 打开的文件 |
| --- | --- |
| 默认值、未设置或空白 | Kura 数据目录下的 `tagdata`。无法获取目录时报告错误。 |
| 旧值 `/var/kura/tagdata` | 原文件存在时继续使用，即使新目录中也有同名文件。只有确认旧文件不存在才改用 Kura 数据目录。无法访问旧库或文件链接失效时会报错。 |
| 其他绝对或相对路径 | 保留路径内部的空格。仅完整默认值具有特殊含义，驱动不会展开其他配置中的变量。 |

“数据库文件”两端误输入的空白会在匹配上表前去掉。例如，` ${kura.data}/tagdata ` 也能使用 Kura 数据目录。若原文件名本身带有首尾空白，驱动优先打开该文件。只有确认原路径不存在时才去掉空白。遇到失效链接或访问错误时，先检查原文件和挂载。

升级前先停写并备份数据库及网关配置。原库在容器可写层或独立挂载中时，先确保替换容器后仍能在原路径访问该文件。驱动不会复制、移动或删除旧库，也不会改写快照中的路径。多个驱动实例应分别指定不同的文件。

复用已有 Docker 数据卷时，先在网关 React 控制台的“部署包”中检查 `yofc-iot-apps-comp` 版本。若仍是旧版，上传并安装新构建的 `com.yofc.iot.apps/com.yofc.iot.apps.comp/target/yofc-iot-apps-comp_0.0.1-SNAPSHOT.dp`。部署包与内部 Bundle 的版本都应高于原版本。等待“OSGi 清单”里的 `com.yofc.iot.yofc-iot-apps-comp` 变为新版本且状态为 `ACTIVE`，再读取一个已知值核对，无需重建驱动。

## 参与贡献

1. Fork 本仓库并创建功能分支。
2. 提交范围明确的修改，完成相关验证。
3. 向 [本仓库](https://github.com/spnettec/kura-iot) 发起 Pull Request，说明修改目的和验证结果。

请保留源码及第三方组件中已有的版权和许可证声明。
