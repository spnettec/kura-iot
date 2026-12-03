# AGENTS.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**YOFC-IOT** is an OSGi bundle-based IoT edge gateway platform built on **Eclipse Kura** and **Eclipse Vert.x**. It produces OSGi bundles (`.jar`) and deployable OSGi Deployment Packages (`.dp` files). The platform supports industrial protocols (OPC UA, PLC4X, Modbus, S7, EtherNet/IP), time-series databases (InfluxDB v1/v2), and embedded databases (H2).

- **Language:** Java 21（`maven-compiler-plugin` `<release>21</release>`；父 POM 为 `org.eclipse.kura:kura-build-parent:6.0.0-SNAPSHOT`）
- **Build:** Apache Maven + Maven Bundle Plugin 6.0.0（多模块，**非 Tycho**）；`kura-dp-maven-plugin` 生成 `.dp`
- **Runtime:** Apache Felix OSGi / Eclipse Kura gateway
- **Remote:** https://github.com/spnettec/kura-iot（分支 `heyoulin-kura`）

## Build Commands

前置条件：`kura-build-parent`、`org.eclipse.kura.api`（`3.0.0-SNAPSHOT`）及匹配的 YOFC PLC4X `2.0.0.B-SNAPSHOT` 已安装到**同一个** Maven 缓存（工作空间 `kura/build-all.sh` 会按此顺序先构建它们）。

快照 DP 与内层 OSGi bundle 使用同一个 `kura.build.qualifier`，默认取 UTC 构建时间（精确到秒）。发布不同载荷时使用新的升序值，因为 Deployment Admin 根据内层 `Bundle-Version` 决定是否更新已装 bundle。Maven 坐标继续为 `-SNAPSHOT`。

```bash
# 全部模块：各模块 target/ 产出 OSGi bundle .jar 与 .dp
mvn clean install

# 跳过测试
mvn clean install -DskipTests

# 单个模块
mvn clean install -pl com.yofc.iot.apps/com.yofc.iot.apps.opcuaserver

# 隔离缓存（必须与 Kura / PLC4X 使用同一缓存）
mvn clean install -Dmaven.repo.local=/absolute/cache
```

## Running Tests

测试使用 **JUnit 5 (Jupiter)**。根 POM 的 `skipTests` 属性为 `false`（2026-10-09 起），所以直接 `mvn install` 就会编译并运行测试；工作空间的 `kura/build-all.sh` 在默认 `RUN_TESTS=0` 时统一传 `-Dmaven.test.skip=true`。

```bash
mvn test                                             # 全部
mvn test -pl com.yofc.iot.apps/com.yofc.iot.apps.opcuaserver   # 单个模块
```

测试不依赖 OSGi 容器或 Docker；连接硬件/外部数据库的既有测试显式禁用（`@Disabled`），不连接生产端点。测试文件在各模块的 `src/test/java/`。构建约定的来源记录见 `MAVEN-MIGRATION.md`。

## Module Structure

```
yofc-iot (root, packaging: pom)
├── com.yofc.iot.api/
│   └── com.yofc.iot.api.comp       # Vert.x runtime + event bus bridge (OSGi hosted)
├── com.yofc.iot.apps/
│   ├── com.yofc.iot.apps.comp      # Core: MQTT v3/v5, HTTP REST/proxy, Groovy filter, H2 driver
│   ├── com.yofc.iot.apps.opcuaserver  # OPC UA server + PLC4X multi-protocol driver
│   ├── com.yofc.iot.apps.abplc     # Allen-Bradley PLC via EtherNet/IP (Kura Driver)
│   ├── com.yofc.iot.apps.ot3001    # OT3001 serial device communication
│   ├── com.yofc.iot.apps.visa      # VISA instrument control (GPIB/TCP/Serial)
│   ├── com.yofc.iot.apps.influxdb  # InfluxDB v2 connector
│   └── com.yofc.iot.apps.influxdbv1 # InfluxDB v1 connector
```

共 8 个 bundle 模块，每个都配置了 `kura-dp-maven-plugin`。`com.yofc.iot.repack/` 目录已整体迁出本仓库：`com.yofc.iot.repack.vertx.db`（重打包的 Vert.x SQL clients + JDBC 驱动）自 2026-05-24 起在 `kura-yofc-runtime` sibling，随 `kura-yofc-runtime.deb` 安装到 `/opt/eclipse/kura/siblings/yofc-runtime/6/`；yofc-iot 应用仍在运行时 Import-Package 其导出的 `io.vertx.*` SQL client 包，应用 MANIFEST 无需改动。原 P2 更新站点 `yofc-repo` 已不存在。

关键版本以根 `pom.xml` 为准：PLC4J `2.0.0.B-SNAPSHOT`、Vert.x `5.2.1`、Netty `4.2.19.Final`、Milo `1.1.4`（内嵌，注意官方 OPC UA 驱动 sibling 用的是 1.1.2）、Jackson 3 `3.2.0`、Paho `1.2.5`、Groovy `5.0.5`、H2 `2.3.232`。

## Key Architecture Patterns

### OSGi Declarative Services

组件用 OSGi DS / Metatype **注解**声明：`@Component(configurationPolicy = ConfigurationPolicy.REQUIRE, immediate = true, …)`、`@Designate(factory = true, ocd = …Cfg.class)`、`@Reference`（部分引用显式 `DYNAMIC`/`OPTIONAL`）。`maven-bundle-plugin` 6.0.0 开启 `_dsannotations=*` 与 `_metatypeannotations=*`，据此生成 MANIFEST 与 SCR 描述符。

生成物只落在 `target/`（`manifestLocation=target/osgi/generated`、`scrLocation=target/generated-scr`），源码树里没有 `OSGI-INF/*.xml` 组件描述符——模块根的 `OSGI-INF/l10n` 只是本地化资源。不要把生成的 MANIFEST 或 SCR 提交进源码目录。

### Eclipse Kura Integration
Heavy use of Kura APIs: `Driver`, `WireComponent`/`WireEmitter`/`WireReceiver`, `AssetHelp`, `ConfigurableComponent`, `SslManagerService`, `CryptoService`. Kura API is scoped as `provided` in Maven.

### Vert.x Event Bus
`com.yofc.iot.api.comp` hosts a Vert.x runtime inside OSGi. `VertxVerticleHost` manages verticle lifecycle dynamically (binds/unbinds `Verticle` services at runtime). An event bus bridge enables external communication.

### Vert.x 5.x Virtual Threads + OSGi PDE Caveat

Vert.x 5.x is a **multi-release JAR**: `VirtualThreadSupport.class` has two versions:
- **Base** (pre-Java 21): `VIRTUAL_THREAD_AVAILABLE = false`
- **Java 21** (`META-INF/versions/21/`): `VIRTUAL_THREAD_AVAILABLE = true`, calls `Thread.ofVirtual()`

**PDE 开发环境问题**：Eclipse PDE 以目录形式加载 bundle（不是 JAR），JVM 多版本 JAR 机制不生效，始终加载基线版 → `VIRTUAL_THREAD_AVAILABLE = false` → `deployVerticle(VIRTUAL_THREAD)` 报 `VertxException: This Java runtime does not support virtual threads`。

**生产环境正常**：bundle 以 JAR 加载，Equinox 走 `JarFile` API 能路由到 `META-INF/versions/21/`。

**正确检测方式**：直接读 `VirtualThreadSupport.VIRTUAL_THREAD_AVAILABLE`（和 `DefaultDeployment.deployment()` 内部检查的字段一致），不要用 try-catch `Thread.ofVirtual()`（JVM 本身支持虚拟线程，只是 Vert.x 内部类加载错了）。

```java
import io.vertx.core.impl.VirtualThreadSupport;

ThreadingModel model = VirtualThreadSupport.VIRTUAL_THREAD_AVAILABLE
    ? ThreadingModel.VIRTUAL_THREAD : ThreadingModel.WORKER;
```

### Industrial Protocols
- **OPC UA:** Eclipse Milo SDK (server + client)
- **PLC4X:** Apache PLC4X (AB-ETH, S7, Modbus, ADS, CANopen, EIP, KNX, Firmata)
- **Custom:** Allen-Bradley EtherNet/IP driver (port 44818)

### Repackaged Dependencies

Historically this repository shipped a `com.yofc.iot.repack.vertx.db` bundle that repackaged Vert.x SQL clients with JDBC drivers (PostgreSQL, MySQL, MSSQL, Oracle) into a single OSGi bundle to resolve OSGi dependency issues. Since 2026-05-24 that bundle lives in the `kura-yofc-runtime` sibling; nothing under `com.yofc.iot.repack/` remains here.

## OSGi Component Registry

Components are defined in `OSGI-INF/*.xml` files. Key services:

| Component | Module | Purpose |
|---|---|---|
| `VertxVerticleHost` | api.comp | Dynamic verticle registry |
| `MqttClientServiceImpl` | apps.comp | MQTT v3 client service |
| `MqttV5ClientServiceImpl` | apps.comp | MQTT v5 client service |
| `GroovyScriptFilter` | apps.comp | Wire Admin Groovy script executor |
| `H2MVStoreDriver` | apps.comp | Embedded H2 driver |
| `OPCUAServerServiceImpl` | apps.opcuaserver | OPC UA server (Milo) |
| `Plc4xDriver` | apps.opcuaserver | Multi-protocol PLC driver |
| `ABPlcDriver` | apps.abplc | Allen-Bradley EtherNet/IP |
| `InfluxdbComponent` | apps.influxdb(v1) | Time-series DB connectors |

## Important Conventions

- **Dependencies are `provided` scoped:** OSGi/Kura APIs, H2, Groovy, Lombok, logging, MQTT, OSGi core -- they are expected to be available in the runtime.
- **Embedded JARs:** Bundles embed dependencies via `<Embed-Directory>lib</Embed-Directory>` in the maven-bundle-plugin config.
- **SCR/manifest:** 由注解生成且只写入 `target/`（`<exportScr>true</exportScr>`）；源码目录只保留 `OSGI-INF/l10n`
- **`.dp` output:** Each module produces a Deployment Package in `target/*.dp` for OSGi deployment.
- **No Docker/K8s:** Deployment target is an OSGi runtime (Apache Felix / Eclipse Kura), not containers.

## Kura Snapshot Behavior (shared host runtime)

yofc-iot bundles are `ConfigurableComponent`s that persist into the same `/opt/eclipse/kura/user/snapshots/snapshot_N.xml` as monorepo + sibling components. Two host-runtime traits to keep in mind when shipping or uninstalling `.dp` packages:

### Orphan entries linger after uninstall

If a `.dp` is uninstalled while its components have configurations in the snapshot, those entries stay in `snapshot_0.xml`. On the next Kura start, monorepo `ConfigurationServiceImpl.loadLatestSnapshotInConfigAdmin()` tries to recreate them, fails to find the `factoryPid`, and logs:

```
WARN  Error creating configuration with pid: <pid> and factory pid: <factoryPid>
```

Kura keeps booting — but the orphans are merged back into every subsequent snapshot, so `snapshot_N.xml` grows unbounded. Cleanup is manual (reinstall the `.dp` → delete via Web UI, or hand-edit `snapshot_0.xml`). This applies to **every** yofc-iot module that registers configurable components (Vertx verticles, MQTT clients, Plc4xDriver, OPC UA server, AB-PLC driver, InfluxDB connectors, …).

When designing a custom wire/orchestration service that references peers by PID, **follow the `WireGraphServiceImpl` pattern** — `getServicePidByKuraServicePid()` returns `null` for missing peers and the calling code silently skips, never throws. Don't NPE the activator.

### Snapshot encryption is config-driven (YOFC fork divergence)

Upstream Eclipse Kura always encrypts `snapshot_N.xml` via `CryptoService`. The YOFC fork (this Kura runtime) reads `kura.snapshots.encrypt` from `/opt/eclipse/kura/framework/kura_custom.properties`:

| Setting | Behavior |
| --- | --- |
| `kura.snapshots.encrypt=true` (default) | Encrypted snapshot, matches upstream |
| `kura.snapshots.encrypt=false` | Plaintext XML on disk |

Practical impact on yofc-iot work:

- **Debugging persisted config**: with encrypt=false you can `cat snapshot_0.xml` to inspect what your component wrote — no master key needed.
- **Sibling install flows**: only the `kura-firewall-only` package (`kura-networking/distrib-firewall`) has a `preinst` that checks every `snapshot_*.xml` starts with an XML declaration and refuses to install on an encrypted snapshot. The normal `kura-networking` package skips snapshot handling on `upgrade`; its fresh-install customization (`customize_snapshot_network.py`) merges config blocks textually into `snapshot_0.xml` and the other `snapshot_*.xml`, which also presumes plaintext. If yofc-iot starts Kura before the networking sibling is installed, set encrypt=false first, or install networking before first `systemctl start kura`.
- Authoritative reference and reasoning live in monorepo `kura/AGENTS.md` § *Snapshot 行为* (same project).

# Codebase Memory MCP — Code Intelligence

This project is indexed by **codebase-memory-mcp**. Always use it BEFORE grep/find or reading files when you need to understand or locate code. The skill at `~/.claude/skills/codebase-memory/` contains the full decision matrix and workflow.

## Quick Reference

| Question | Tool |
|----------|------|
| Who calls X? | `trace_path(direction="inbound")` |
| What does X call? | `trace_path(direction="outbound")` |
| Find by name | `search_graph(name_pattern="...")` |
| Dead code | `search_graph(max_degree=0)` |
| Impact of changes | `detect_changes()` |
| Architecture overview | `get_architecture(aspects=["all"])` |
| Read source | `get_code_snippet(qualified_name="...")` |

## Exploration Workflow

`list_projects` → `get_graph_schema` → `search_graph` → `get_code_snippet`

> If the repository hasn't been indexed yet, run: `codebase-memory-mcp cli index_repository '{"repo_path": "/path/to/repo"}'`
