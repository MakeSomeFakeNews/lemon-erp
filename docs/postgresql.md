# PostgreSQL 部署

柠檬 ERP 支持在空的 PostgreSQL 17 数据库安装。MySQL 仍是默认数据库。两种驱动都打进同一个后端 jar，开发和生产环境根据 `DB_URL` 选择驱动、分页语法和工作流方言。

**已有 MySQL 账套请勿直接切换连接。** 初始化脚本只建立表和基础数据，不搬运订单、凭证、工作流或附件。`sql/upgrade/` 根目录下的脚本适用于 MySQL。已有 PostgreSQL 库请先备份，再按日期执行 [PostgreSQL 增量脚本](../sql/upgrade/postgresql/) 中尚未应用的变更。

例如，已有 PostgreSQL 测试库升级到支持拣货出库运费的版本时，使用拥有业务表的账号执行以下命令。升级保留历史单据，之前已生成的应付单需单独核对。

```bash
psql -X -h localhost -U lemon -d lemon_erp -v ON_ERROR_STOP=1 -1 -f sql/upgrade/postgresql/20261223_delivery_freight.sql
```

## 直接部署

准备 PostgreSQL 17、对应的 `psql` 客户端和 Redis。以下示例使用本机数据库，应用账号为 `lemon`，管理员账号为 `postgres`。如使用托管数据库，可由管理员提供一个 UTF-8 空库，并授予应用账号在 `public` 下建表的权限。应用账号需要拥有业务表，Flowable 初次启动和升级时也需要执行 DDL。

1. 在项目根目录运行以下命令生成脚本。源码方式需要 Python 3.9 或更高版本。使用已包含 `init-postgresql.sql` 的发布包时，可直接使用包内文件，按实际位置调整下方路径。

   ```bash
   python3 scripts/generate_postgresql.py > sql/init-postgresql.sql
   ```

2. 新建普通登录角色及空库。已有合适的角色和空库可跳过此步。

   ```bash
   createuser -h localhost -U postgres --pwprompt lemon
   createdb -h localhost -U postgres -O lemon -E UTF8 -T template0 lemon_erp
   ```

3. 以应用账号在同一个事务中导入。遇到错误时整个导入回滚。脚本不删除旧表，已有同名表时导入会失败。

   ```bash
   psql -X -h localhost -U lemon -d lemon_erp -v ON_ERROR_STOP=1 -1 -f sql/init-postgresql.sql
   ```

4. 设置连接参数，启动后端。生产环境请通过部署平台注入这些变量，并按[生产配置](development.md#多环境配置)设置 Redis、JWT、上传目录等参数。

   ```bash
   export DB_URL='jdbc:postgresql://localhost:5432/lemon_erp'
   export DB_USERNAME=lemon
   printf '数据库密码 '
   read -rs DB_PASSWORD
   export DB_PASSWORD
   ./gradlew bootRun
   ```

## Docker Compose

使用支持 `!override` 的 Docker Compose（本项目在 v2.40.3 上验证配置）。源码部署先在项目根目录生成 `sql/init-postgresql.sql`，Docker 发布包内已包含该文件。

```bash
cd docker
cp .env.example .env    # 首次部署时执行，已有 .env 请保留
# 编辑 .env，分别设置 POSTGRES_PASSWORD、DB_PASSWORD、REDIS_PASSWORD 和 JWT_SECRET
docker compose -f docker-compose.yml -f docker-compose.postgresql.yml up -d --build
```

使用发布包时去掉 `--build`。后续查看日志、停止或更新时也要带上相同的两个 `-f` 参数。`POSTGRES_PASSWORD` 属于数据库管理员，后端使用普通账号 `lemon` 和 `DB_PASSWORD`。初始化仅在独立的 `postgres-data` 空卷上执行。若数据库已有数据，修改环境变量不会自动修改库内密码。

## 租户独立数据库

开启 SaaS 模式后，租户可以使用独立的 PostgreSQL 数据库（见 [租户独立数据库](development.md#租户独立数据库)）。先由管理员建好空库并授予建表权限，再在「租户管理」中新建租户。后端需要能读到 PostgreSQL 建表脚本：源码打包前先生成 `sql/init-postgresql.sql`（会打进 jar）；使用 Docker Compose 时已挂载该文件，不用处理。

```bash
createdb -h localhost -U postgres -O lemon -E UTF8 -T template0 lemon_tenant_a
```

## 维护与验证

- 表结构和种子数据统一维护在 `sql/init.sql`。生成器转换字段类型、索引、注释和自增序列，并保留菜单等预留编号。请勿手工维护生成文件。
- 新增表结构时，在修改公共脚本后重新生成 PostgreSQL 版本并导入空库验证。已有 PostgreSQL 库的变更需单独提供 PostgreSQL 增量 SQL。
- 优先使用两种数据库共用的 SQL。确有方言区别时，在 MyBatis XML 用 `_databaseId == 'postgresql'` 选择 PostgreSQL 语句。布尔开关沿用 0/1，日期按业务本地时间存储。PostgreSQL 的文本比较默认区分大小写，空值排序也与 MySQL 有差异。
- 在本机临时空库完成上述初始化后（MySQL 8.4 直接导入 `sql/init.sql`），可用 `./gradlew :lemon-admin:bootJar` 和 `python3 scripts/check_database.py` 检查启动、默认账号登录、租户菜单和分页。仅对一次性测试库执行，检查会写入登录记录并由工作流引擎创建表。运行前需设置上述三个数据库环境变量。
- CI 还会在两个空库分别运行 `python3 scripts/check_database.py --delivery --sales`。该选项会实际新增物料、客户、承运商和库存，分两批拣货出库并检查现付支出及月结应付。`--sales` 会额外创建非库存型销售、项目和服务工单并实际制证，核对税率及预览分录。请勿在业务库运行。
