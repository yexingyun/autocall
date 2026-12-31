# AutoCall 授权系统

AutoCall 授权系统由 Android 客户端、管理员工作台、代理工作台和服务端 API 组成。管理员可为代理开通账号；代理通过专属链接邀请用户注册，系统在注册时记录代理归属，首次登录 App 时绑定设备并开始试用。卡密仍可分配给代理，系统不保存代理售价或佣金。

## 项目结构

- `AndroidAPP/`：现有 Android 客户端。授权/账号新界面使用 Kotlin + Jetpack Compose；稳定的 AutoCall 功能仍保留 Java 实现。
- `license-server/`：Kotlin + Spring Boot API、Flyway PostgreSQL migration 和服务端测试。
- `admin-web/`：React + TypeScript 单一管理员工作台。
- `deployment/`：Docker Compose、Caddy HTTPS 入口和环境变量模板。
- `docs/agent-license-system-design.md`：完整产品与技术设计。

## 本地开发与验证

### 服务端

需要 PostgreSQL，并在环境中设置：

```text
DATABASE_URL=jdbc:postgresql://localhost:5432/autocall
DATABASE_USERNAME=autocall
DATABASE_PASSWORD=本地数据库密码
LICENSE_KEY_PEPPER=至少32字节的独立随机密钥
INITIAL_ADMIN_USERNAME=管理员账号
INITIAL_ADMIN_PASSWORD=至少12个字符的初始管理员密码
```

使用 Gradle Wrapper 运行测试和打包：

```sh
AndroidAPP/gradlew -p license-server test bootJar
```

首次启动会通过 `INITIAL_ADMIN_*` 创建管理员。若数据库已有管理员，后续修改这些变量不会重置管理员密码。卡密明文只在生成批次的响应中返回；数据库只保存带 pepper 的 HMAC 摘要。

### 管理员工作台

```sh
cd admin-web
npm ci
npm run dev
```

Vite 将 `/api` 请求代理到 `http://localhost:8080`。生产构建与依赖安全检查：

```sh
npm run build
npm audit
```

### Android 客户端

Debug 默认 API 地址为 Android 模拟器可访问的 `http://10.0.2.2:8080`。使用真实设备或其他服务器时，可通过 Gradle 属性覆盖 `autocallApiBaseUrl`。Release 构建强制要求 HTTPS API 地址：

```sh
cd AndroidAPP
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease -PautocallApiBaseUrl=https://api.example.com
```

Release 仍需按 `AndroidAPP/README.md` 配置签名属性。不要把服务端密钥、数据库凭据或签名密钥写入 Android 客户端。

## VPS 部署

在服务器安装 Docker Compose，进入 `deployment/`，复制并编辑环境变量模板：

```sh
cd deployment
cp .env.example .env
```

为 `DATABASE_PASSWORD`、`LICENSE_KEY_PEPPER` 和初始管理员密码设置独立强随机值；设置指向服务器域名的 `DOMAIN`。不要提交实际 `.env` 文件。启动：

```sh
docker compose up -d --build
docker compose ps
```

Caddy 自动申请 HTTPS 证书；只有 Caddy 暴露公网 80/443 端口。PostgreSQL 只在内部网络中运行。部署前确保域名 DNS 已指向服务器，防火墙允许 80/443，且服务器时钟同步。应配置数据库定期备份、异地保存及恢复演练；单机 Docker 卷本身不构成备份。

当前开发环境没有 Docker 或 PostgreSQL，因此 Compose 部署和数据库集成流程需要在具备这些组件的服务器/测试环境验证。

管理员工作台当前使用密码登录和带角色校验的会话令牌；**正式对公网开放前还需要补管理员 MFA**，并完成 PostgreSQL 集成测试、备份恢复演练和真实域名 HTTPS 验证。

### 本机演示部署

仅本机演示可使用 `admin/admin`。此配置通过 Docker Compose 将 Web/API 端口绑定到 `127.0.0.1`，不可用于公网服务器：

```sh
cd deployment
cp .env.local.example .env.local
docker compose -f docker-compose.local.yml --env-file .env.local up -d --build
```

浏览器打开 `http://127.0.0.1:5173`，管理员账号和密码均为 `admin`。正式部署仍必须使用 `.env.example` 中独立强密码；服务端默认拒绝弱管理员密码。

## 代理推广流程

1. 管理员在“代理档案”创建或选择代理，点击“开通 / 重置密码”，设置代理登录名。系统生成独立初始密码，仅在操作时显示一次；已有账号可从同一入口重置密码。
2. 代理打开 `/agent` 使用账号和初始密码登录，修改密码后复制专属注册链接并分享。重置密码会使原密码及已登录会话失效，代理下次登录时需再次修改密码。
3. 用户打开链接注册；账号创建时即保存代理 ID，用户管理中可查看所属代理。
4. 管理员先在“版本发布”发布支持首次绑定的 APK（当前 Android versionCode 为 5）；用户注册后下载并用刚注册的账号密码登录，首次登录绑定设备并开始试用。

旧版客户端不支持网页注册后的首次绑定；原有直接注册及一键注册流程不受影响。代理停用后不能登录或接收新注册用户，已归属用户保留原代理记录。

### 试用设备标识升级说明

新版注册和推广账号首次绑定要求 Android 客户端提供设备标识，服务端只保存该标识的带密钥摘要。旧版客户端仍可使用已有账号登录，但旧版的新注册、设备一键注册和推广账号首次绑定在服务端升级后会失败；发布前应准备好 versionCode 5 的正式签名 APK，并安排客户端与服务端的升级窗口。

已存在的账号需要先在新版客户端联网验证一次，服务端才能登记该设备标识；无法追溯升级前已卸载的客户端。设备标识可能因恢复出厂设置、系统或应用签名变化而改变，也可能被修改的客户端伪造，不能作为可靠的设备证明。请为误判和换机准备人工处理流程。备份数据库的同时必须安全备份原有 LICENSE_KEY_PEPPER；更换该密钥会使历史标识和卡密摘要无法匹配。

服务端可接收可选的 OAID 并与 Android ID 分别检查，任一历史标识命中即不赠送试用，但仍创建账号以供兑换卡密。当前 Android 客户端尚未接入 OAID 获取，因此实际上只发送 Android ID；部署前不得将其视为双标识防护。已领取试用的旧账号在升级后联网时才会补登记，无法追溯未联网升级的历史设备。
