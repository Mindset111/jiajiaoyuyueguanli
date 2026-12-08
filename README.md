# 家教预约管理系统

基于 Spring Boot + MyBatis-Plus + Shiro 的家教预约平台，包含学生端、教师端与管理后台。
系统支持教师/课程浏览、预约下单、支付与取消、评价留言、收藏、资讯公告等业务。

> **本仓库的重点在后端。**
> 前端页面由代码生成器产出的 Vue 模板构成（`resources/admin`、`resources/front`），
> 我在这个项目上做的工作集中在**并发安全、缓存设计与数据一致性**，
> 相关改动见 [核心改造](#核心改造) 一节，每一处都对应到具体代码位置和实测结果。

---

## 技术栈

| 层次 | 选型 |
|---|---|
| 运行时 | JDK 8 |
| 框架 | Spring Boot 2.2.2 |
| ORM | MyBatis-Plus 2.3 + MyBatis 2.1.1（XML 手写复杂查询） |
| 数据库 | MySQL 8.0（InnoDB） |
| 缓存 | Redis + Spring Data Redis（Lettuce 连接池） |
| 权限 | Shiro 1.3.2 + 自定义 Token 拦截器 |
| 工具 | Fastjson、Hutool、Apache POI |
| 构建 | Maven |

---

## 核心改造

接手时预约链路上有几个典型的"单机能跑、并发就出错"的写法。下面按问题、原因、方案、落点逐条说明。

### 1. 预约创建的 check-then-act 竞态

**问题**：`/jiaoshiYuyue/add` 原本是「先查有没有重复预约，没有再插入」：

```java
JiaoshiYuyueEntity exist = service.selectOne(wrapper);  // 1. 查
if (exist == null) {
    service.insert(jiaoshiYuyue);                       // 2. 插
}
```

两个请求同时执行时，都在第 1 步查到"没有重复"，然后双双 INSERT —— 同一用户对同一教师产生两张预约单。

**方案**：应用层判断保留（用于给用户友好提示），但把最终裁决权交给数据库。

- 创建逻辑从 Controller 下沉到 `JiaoshiYuyueServiceImpl.createYuyue()`；
- 方法加 `@Transactional(rollbackFor = Exception.class)` 明确事务边界
  （**必须在有代理的 Service 上，加在 Controller 上不生效**）；
- 新增联合唯一索引 `uk_jiaoshi_yonghu_types (jiaoshi_id, yonghu_id, jiaoshi_yuyue_types)`；
- 捕获 `DuplicateKeyException`，转成业务提示而不是 500。

**落点**：`service/impl/JiaoshiYuyueServiceImpl.java`、`sql/migration-2026-12-08-concurrency-and-index.sql`

### 2. 余额更新丢失（读改写）

**问题**：支付回调里是「读出实体 → 内存里加 → 整个实体写回」。两笔并发支付各 +50，实际只加了 50：
后写的那次用旧值覆盖了先写的。

**方案**：改为原子 UPDATE，把加法交给数据库，依靠 InnoDB 行锁串行化同一行的并发更新：

```sql
UPDATE jiaoshi SET new_money = new_money + #{amount} WHERE id = #{id}
```

同理处理用户余额，并**在余额变动后主动删除该教师的详情缓存**，避免读到旧值。

**落点**：`dao/JiaoshiDao.java`、`dao/YonghuDao.java` 及对应 XML

### 3. 支付 / 取消没有幂等

**问题**：用户连点两次"支付"、或前端超时后重试，会重复入账、重复退款。原代码没有任何状态前置校验。

**方案**：用一条带条件的 UPDATE 实现 CAS 状态机，把"判断"和"修改"合成单个原子操作：

```sql
UPDATE jiaoshi_yuyue
SET jiaoshi_yuyue_types = #{target}
WHERE id = #{id} AND jiaoshi_yuyue_types <> #{target}
```

用**影响行数**判断是否为首次操作：`affected = 1` 才继续做余额变更，`affected = 0` 直接返回成功（幂等）。
状态推进与余额变更放进同一个事务，不会出现"单已支付但余额没加"的中间态。

**落点**：`JiaoshiYuyueDao.markPaid()` / `markCancelled()`，`JiaoshiYuyueServiceImpl`

### 4. 教师详情每次直连数据库

**问题**：`/jiaoshi/info/{id}` 是前端打开详情页必经的接口，读多写极少，但每次都打 MySQL。

**方案**：新增 `CacheService.getOrLoad()` 统一封装读穿逻辑，采用 Cache Aside 模式：

| 机制 | 做法 | 目的 |
|---|---|---|
| 空值占位 | 查不到时写入 `__NULL__`，TTL 60s | 防穿透：同一个不存在的 id 不会反复打库 |
| TTL 抖动 | 基础 30 分钟 + 0~300s 随机值 | 防雪崩：避免批量 key 同时失效 |
| 异常降级 | 所有 Redis 操作 try-catch，失败只记 warn 并回源 | 缓存挂了不影响主流程 |
| 写后删除 | 余额/资料变更后 `del` 对应 key | 保证最终一致 |

序列化统一用 fastjson 转字符串存 `StringRedisTemplate`，避免 JDK 序列化的不可读与跨版本不兼容。

**落点**：`config/RedisConfig.java`、`utils/CacheService.java`、`controller/JiaoshiController.info()`

### 5. 缺少查询索引

`jiaoshi_yuyue` 表除主键外**没有任何索引**，按用户/教师查预约全部是全表扫描。补充：

| 索引 | 支撑的查询 |
|---|---|
| `uk_jiaoshi_yonghu_types` | 唯一约束，并发重复预约兜底 |
| `idx_yonghu_types` | 用户查"我的预约" |
| `idx_jiaoshi_types` | 教师查"我的接单" |
| `idx_types_mone (jiaoshi_types, jiaoshi_mone)` | 首页按类型筛选 + 按价格排序（最左前缀） |
| `idx_delete` | MyBatis-Plus 逻辑删除条件 |

> 迁移脚本里包含**清理历史重复预约**的 DELETE。库里确实存在 2 组重复数据，
> 不清理会导致唯一索引创建失败。脚本开头附有备份命令与完整回滚语句。

### 附带修复：历史零日期导致详情接口 500

`jiaoshi` 表里存在 `0000-00-00 00:00:00` 的历史数据，MySQL Connector/J 8.x 默认禁止读取零日期，
导致按主键查全字段的接口直接抛 `Zero date value prohibited`（列表接口不查这些行，所以一直没暴露）。
连接串补充 `zeroDateTimeBehavior=convertToNull` 兜底。更彻底的做法是清洗数据，属独立事项。

---

## 实测结果

以下数据来自本地实际启动后的接口调用与日志核对，不是纸面推演：

| 验证项 | 方法 | 结果 |
|---|---|---|
| 缓存命中 | 连续两次调用 `/jiaoshi/info/1`，统计日志中 `FROM jiaoshi WHERE id` 出现次数 | **1 次**（第二次未打库） |
| TTL 抖动 | `TTL jjy:jiaoshi:detail:1` | **1931s** = 1800 基础值 + 131 随机抖动 |
| 穿透保护 | 查询不存在的 id `99999` | 写入 `__NULL__`，**TTL 恰为 60s**，重复查询不打库 |
| 支付幂等 | 同一笔预约连续支付两次，读取教师余额 | **0 → 180.46 → 180.46**（未翻倍） |
| 缓存降级 | 不启动 Redis 直接启动应用 | **正常启动（4.1s）**，接口回源照常返回 |

---

## 快速开始

### 1. 建库

```bash
mysql -uroot -p -e "CREATE DATABASE jiajiaoyuyueguanli DEFAULT CHARSET utf8mb4;"
mysql -uroot -p jiajiaoyuyueguanli < sql/db.sql
```

### 2. 执行索引迁移（可选，但推荐）

```bash
mysqldump -uroot -p jiajiaoyuyueguanli > backup_before_migration.sql
mysql -uroot -p jiajiaoyuyueguanli < sql/migration-2026-12-08-concurrency-and-index.sql
```

### 3. 配置数据库连接

复制模板并填入自己的账号密码（真实配置文件已被 `.gitignore` 排除）：

```bash
cp src/main/resources/application-local.yml.example src/main/resources/application-local.yml
```

### 4. 启动

```bash
mvn spring-boot:run
```

访问 `http://localhost:8080/jiajiaoyuyueguanli`

**Redis 不是必选项**：未启动时应用仍能正常启动，缓存层自动降级回源数据库（这条路径已实测）。

---

## 接口说明

统一前缀 `/jiajiaoyuyueguanli`，除登录注册外均需在请求头带 `Token`。

| 模块 | 路径 | 说明 |
|---|---|---|
| 用户 | `POST /yonghu/login`、`POST /yonghu/register` | 登录 / 注册 |
| 教师 | `GET /jiaoshi/page`、`/jiaoshi/list`、`/jiaoshi/info/{id}` | 分页、列表、详情（详情走缓存） |
| 预约 | `POST /jiaoshiYuyue/add` | 创建预约（事务 + 唯一索引兜底） |
| 预约 | `POST /jiaoshiYuyue/receiving` | 确认支付（CAS 幂等） |
| 预约 | `POST /jiaoshiYuyue/refund` | 取消退款（CAS 幂等） |
| 课程 | `/kecheng/*` | 课程增删改查 |
| 互动 | `/jiaoshiCommentback/*`、`/kechengLiuyan/*`、`/forum/*` | 评价、留言、论坛 |
| 其他 | `/news/*`、`/dictionary/*`、`/file/*` | 资讯、字典、文件上传 |

其余资源遵循同一套约定：`/page` 分页、`/list` 列表、`/info/{id}` 详情、`/save` 新增、`/update` 修改、`/delete` 删除。

---

## 目录结构

```
jiajiaoyuyueguanli
├── pom.xml
├── sql
│   ├── db.sql                                   # 建表 + 示例数据（14 张表）
│   └── migration-2026-12-08-concurrency-and-index.sql
└── src/main
    ├── java/com
    │   ├── controller/      # 15 个接口类
    │   ├── service/impl/    # 业务实现（并发改造主要落点）
    │   ├── dao/             # Mapper 接口（原子更新、CAS 状态推进）
    │   ├── entity/          # 实体与 View 对象
    │   ├── config/          # RedisConfig
    │   ├── utils/           # CacheService、R、PageUtils
    │   └── interceptor/     # Token 鉴权
    └── resources
        ├── mapper/          # MyBatis XML
        ├── admin/           # 管理后台前端（Vue 模板产出）
        ├── front/           # 用户端前端（Vue 模板产出）
        └── static/          # 前端构建产物
```

---

## 已知限制

写在前面，避免误导：

- **前端非本人开发**，是代码生成器产出的 Vue 模板；仓库语言统计里的 JavaScript 主要来自这些模板，后端代码集中在 `src/main/java`。
- **用户密码为明文比对**，未做加盐哈希，这是模板遗留问题，尚未改造。
- **缺少单元测试**，当前验证方式是启动应用 + 实际调用接口 + 核对日志与 Redis 状态。
- 库中存在历史零日期数据，目前用驱动参数兜底，未做数据清洗。

## 后续计划

- [ ] 密码改为 BCrypt 加盐存储，登录兼容旧数据平滑迁移
- [ ] Token 从数据库迁移到 Redis，支持服务端主动失效与单点登出
- [ ] 教师列表页接入缓存（当前只缓存了详情）
- [ ] 补充 JUnit + MockMvc 测试，覆盖并发预约与幂等两个关键场景
- [ ] 提供 Docker Compose，一键拉起 MySQL + Redis + 应用
