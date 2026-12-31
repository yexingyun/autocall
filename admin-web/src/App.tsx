import { useCallback, useEffect, useMemo, useState } from "react";
import type { FormEvent } from "react";
import {
  api,
  getToken,
  post,
  put,
  patch,
  setToken,
} from "./api";
import type { Agent, AuditLog, LicenseKey, PageResponse, Plan, User } from "./api";

type Section = "overview" | "cards" | "users" | "agents" | "plans" | "settings" | "audit" | "releases";
type LoginResponse = { accessToken: string };
type CreatedKeys = { batchId: string; keys: string[] };
type DashboardStats = { totalUsers: number; activeUsers: number; activeLicenses: number; activeAgents: number; totalKeys: number; redeemedKeys: number };
type DataSet = { agents: Agent[]; plans: Plan[]; keys: LicenseKey[]; keysTotal: number; users: User[]; usersTotal: number; trialSeconds: number; stats: DashboardStats };

const emptyData: DataSet = { agents: [], plans: [], keys: [], keysTotal: 0, users: [], usersTotal: 0, trialSeconds: 172800, stats: { totalUsers: 0, activeUsers: 0, activeLicenses: 0, activeAgents: 0, totalKeys: 0, redeemedKeys: 0 } };
const sections: { id: Section; title: string; glyph: string }[] = [
  { id: "overview", title: "总览", glyph: "◫" },
  { id: "cards", title: "卡密管理", glyph: "▤" },
  { id: "users", title: "用户管理", glyph: "♙" },
  { id: "agents", title: "代理档案", glyph: "◇" },
  { id: "plans", title: "套餐管理", glyph: "◷" },
  { id: "releases", title: "版本发布", glyph: "↑" },
  { id: "settings", title: "系统设置", glyph: "⚙" },
  { id: "audit", title: "操作审计", glyph: "⌕" },
];

export default function App() {
  const path = window.location.pathname;
  if (path === "/agent") return <AgentPortal />;
  if (path === "/register") return <ReferralRegistration />;
  return <AdminApp />;
}

function AdminApp() {
  const [token, updateToken] = useState(getToken());
  const [section, setSection] = useState<Section>("overview");
  const [data, setData] = useState(emptyData);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [createdKeys, setCreatedKeys] = useState<CreatedKeys | null>(null);
  const [auditLogs, setAuditLogs] = useState<AuditLog[]>([]);
  const [keyPage, setKeyPage] = useState(0);
  const [userPage, setUserPage] = useState(0);

  const reload = useCallback(async () => {
    setBusy(true);
    setError("");
    try {
      const [agents, plans, keys, users, trial, logs, stats] = await Promise.all([
        api<Agent[]>("/admin/agents"),
        api<Plan[]>("/admin/plans"),
        api<PageResponse<LicenseKey>>(`/admin/license-keys?page=${keyPage}&pageSize=100`),
        api<PageResponse<User>>(`/admin/users?page=${userPage}&pageSize=100`),
        api<{ durationSeconds: number }>("/admin/trial-duration"),
        api<AuditLog[]>("/admin/audit-logs"),
        api<DashboardStats>("/admin/dashboard"),
      ]);
      setData({
        agents,
        plans,
        keys: keys.items,
        keysTotal: keys.total,
        users: users.items,
        usersTotal: users.total,
        trialSeconds: trial.durationSeconds,
        stats,
      });
      setAuditLogs(logs);
    } catch (caught) {
      setError(errorMessage(caught));
      if (!getToken()) updateToken(null);
    } finally {
      setBusy(false);
    }
  }, [keyPage, userPage]);

  useEffect(() => {
    if (token) void reload();
  }, [token, reload]);

  async function runAction(action: () => Promise<unknown>, success?: string) {
    setError("");
    setNotice("");
    try {
      await action();
      if (success) setNotice(success);
      await reload();
    } catch (caught) {
      setError(errorMessage(caught));
    }
  }

  async function signOut() {
    try {
      await post("/auth/logout");
    } catch {
      // Local logout still clears the browser-held token if the server is unavailable.
    }
    setToken(null);
    updateToken(null);
    setData(emptyData);
    setCreatedKeys(null);
  }

  if (!token) {
    return (
      <LoginScreen
        onLogin={(nextToken) => {
          setToken(nextToken);
          updateToken(nextToken);
        }}
      />
    );
  }

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">A</div>
          <div>
            <strong>AutoCall</strong>
            <span>授权管理平台</span>
          </div>
        </div>
        <div className="side-label">管理中心</div>
        <nav>
          {sections.map((item) => (
            <button
              className={`nav-item ${section === item.id ? "selected" : ""}`}
              key={item.id}
              onClick={() => {
                setSection(item.id);
                if (item.id === "overview") setUserPage(0);
              }}
            >
              <span className="nav-glyph">{item.glyph}</span>
              {item.title}
              {section === item.id && <span className="nav-active" />}
            </button>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <div className="secure-note"><span className="online-dot" /> 管理员专用工作台</div>
          <button className="logout-button" onClick={() => void signOut()}>退出登录</button>
        </div>
      </aside>

      <main className="main-area">
        <header className="topbar">
          <div>
            <div className="breadcrumb">AutoCall <span>/</span> {sections.find((item) => item.id === section)?.title}</div>
            <h1>{sectionTitle(section)}</h1>
          </div>
          <div className="topbar-actions">
            <span className="today-label">{new Date().toLocaleDateString("zh-CN", { year: "numeric", month: "long", day: "numeric" })}</span>
            <div className="avatar">管</div>
          </div>
        </header>

        {(error || notice) && (
          <div className={`feedback ${error ? "feedback-error" : "feedback-success"}`} role="status">
            <span>{error || notice}</span>
            <button onClick={() => { setError(""); setNotice(""); }} aria-label="关闭提示">×</button>
          </div>
        )}

        {busy && <div className="loading-bar" />}
        {section === "overview" && <Overview data={data} onNavigate={setSection} />}
        {section === "cards" && (
          <Cards
            data={data}
            page={keyPage}
            onPage={setKeyPage}
            onIssue={async (payload) => {
              setError("");
              try {
                const result = await post<CreatedKeys>("/admin/license-keys", payload);
                setCreatedKeys(result);
                if (keyPage !== 0) setKeyPage(0);
                else await reload();
              } catch (caught) {
                setError(errorMessage(caught));
                throw caught;
              }
            }}
            onAssign={(keyId, agentId) => runAction(
              () => post(`/admin/license-keys/${keyId}/assign`, { agentId }),
              "卡密已分配给代理。",
            )}
            onFreeze={(keyId) => runAction(
              () => post(`/admin/license-keys/${keyId}/freeze`),
              "卡密已冻结。",
            )}
          />
        )}
        {section === "users" && (
          <Users
            users={data.users}
            total={data.usersTotal}
            page={userPage}
            onPage={setUserPage}
            onStatus={(userId, status) => runAction(
              () => patch(`/admin/users/${userId}/status`, { status }),
              "用户状态已更新。",
            )}
            onUnbind={(userId) => runAction(
              () => post(`/admin/users/${userId}/unbind-device`),
              "设备已解绑；用户需重新绑定设备。",
            )}
          />
        )}
        {section === "agents" && (
          <Agents
            agents={data.agents}
            onCreate={(body) => runAction(() => post("/admin/agents", body), "代理档案已创建。")}
            onToggle={(agent) => runAction(
              () => patch(`/admin/agents/${agent.id}`, { active: !agent.active }),
              agent.active ? "代理档案已停用。" : "代理档案已启用。",
            )}
          />
        )}
        {section === "plans" && (
          <Plans
            plans={data.plans}
            onCreate={(body) => runAction(() => post("/admin/plans", body), "套餐已创建。")}
          />
        )}
        {section === "settings" && (
          <Settings
            duration={data.trialSeconds}
            onSave={(durationSeconds) => runAction(
              () => put("/admin/trial-duration", { durationSeconds }),
              "试用时长已更新。此设置只影响新注册用户。",
            )}
          />
        )}
        {section === "audit" && <AuditLogs logs={auditLogs} />}
        {section === "releases" && <Releases />}
      </main>
      {createdKeys && <KeyReveal batch={createdKeys} onClose={() => setCreatedKeys(null)} />}
    </div>
  );
}

function LoginScreen({ onLogin }: { onLogin: (token: string) => void }) {
  const [loginName, setLoginName] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      const response = await post<LoginResponse>("/admin/auth/login", { loginName, password });
      onLogin(response.accessToken);
    } catch (caught) {
      setError(errorMessage(caught));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="login-page">
      <div className="login-decoration decoration-one" />
      <div className="login-decoration decoration-two" />
      <form className="login-card" onSubmit={(event) => void submit(event)}>
        <div className="brand-mark login-mark">A</div>
        <div className="eyebrow">ADMIN CONSOLE</div>
        <h1>欢迎回来</h1>
        <p>登录 AutoCall 管理员工作台</p>
        {error && <div className="inline-error">{error}</div>}
        <label>管理员账号<input autoComplete="username" value={loginName} onChange={(event) => setLoginName(event.target.value)} required /></label>
        <label>密码<input type="password" autoComplete="current-password" value={password} onChange={(event) => setPassword(event.target.value)} required /></label>
        <button className="primary-button login-submit" disabled={busy}>{busy ? "正在登录…" : "安全登录"} <span>→</span></button>
        <div className="login-foot"><span className="online-dot" /> 管理访问采用加密令牌</div>
      </form>
    </div>
  );
}

function Overview({ data, onNavigate }: { data: DataSet; onNavigate: (section: Section) => void }) {
  const recent = [...data.users].sort((a, b) => b.createdAt.localeCompare(a.createdAt)).slice(0, 5);
  const stats = [
    { title: "用户总数", value: data.stats.totalUsers.toLocaleString(), detail: `${data.stats.activeUsers} 个正常账号`, mark: "人", color: "violet" },
    { title: "当前有效授权", value: data.stats.activeLicenses.toLocaleString(), detail: "试用及付费授权", mark: "盾", color: "blue" },
    { title: "代理档案", value: data.stats.activeAgents.toLocaleString(), detail: "活跃代理记录", mark: "◇", color: "amber" },
    { title: "已兑换卡密", value: data.stats.redeemedKeys.toLocaleString(), detail: `${data.stats.totalKeys} 张卡密已建档`, mark: "卡", color: "green" },
  ];

  return (
    <div className="page-content">
      <div className="welcome-panel">
        <div>
          <span className="welcome-kicker">授权运营概况</span>
          <h2>掌握产品授权状态，<em>让运营更简单。</em></h2>
          <p>在这里管理用户、代理档案与卡密。卡密价格由代理线下自行决定，平台不记录售价。</p>
        </div>
        <div className="welcome-art" aria-hidden="true"><div className="art-ring ring-a" /><div className="art-ring ring-b" /><div className="art-core">AC</div></div>
      </div>
      <div className="stats-grid">
        {stats.map((stat) => (
          <div className="stat-card" key={stat.title}>
            <div className={`stat-icon ${stat.color}`}>{stat.mark}</div>
            <div className="stat-title">{stat.title}</div>
            <div className="stat-value">{stat.value}</div>
            <div className="stat-detail">{stat.detail}</div>
          </div>
        ))}
      </div>
      <div className="content-grid">
        <section className="panel recent-panel">
          <div className="panel-heading"><div><h3>最近注册</h3><p>最新加入的 AutoCall 用户</p></div><button className="text-button" onClick={() => onNavigate("users")}>查看用户 <span>→</span></button></div>
          {recent.length === 0 ? <EmptyState text="暂时还没有注册用户" /> : (
            <div className="table-scroll"><table><thead><tr><th>账号</th><th>授权到期</th><th>账号状态</th><th>注册时间</th></tr></thead><tbody>
              {recent.map((user) => <tr key={user.id}><td><div className="user-cell"><div className="mini-avatar">{user.loginName.slice(0, 1).toUpperCase()}</div><strong>{user.loginName}</strong></div></td><td>{formatDate(user.licenseExpiresAt)}</td><td><StatusPill value={user.status} /></td><td>{formatDate(user.createdAt)}</td></tr>)}
            </tbody></table></div>
          )}
        </section>
        <section className="panel quick-panel">
          <div className="panel-heading"><div><h3>快捷操作</h3><p>常用管理入口</p></div></div>
          <button className="quick-action" onClick={() => onNavigate("cards")}><span className="quick-icon violet">▤</span><span><strong>生成并分配卡密</strong><small>创建批次并发给代理</small></span><b>→</b></button>
          <button className="quick-action" onClick={() => onNavigate("agents")}><span className="quick-icon amber">◇</span><span><strong>新增代理档案</strong><small>记录代理信息，供卡密分配</small></span><b>→</b></button>
          <button className="quick-action" onClick={() => onNavigate("settings")}><span className="quick-icon blue">◷</span><span><strong>设置试用时长</strong><small>当前 {formatDuration(data.trialSeconds)}</small></span><b>→</b></button>
        </section>
      </div>
    </div>
  );
}

function Cards({
  data,
  page,
  onPage,
  onIssue,
  onAssign,
  onFreeze,
}: {
  data: DataSet;
  page: number;
  onPage: (page: number) => void;
  onIssue: (body: { planId: string; agentId: string | null; quantity: number }) => Promise<void>;
  onAssign: (keyId: string, agentId: string) => void;
  onFreeze: (keyId: string) => void;
}) {
  const [planId, setPlanId] = useState("");
  const [agentId, setAgentId] = useState("");
  const [quantity, setQuantity] = useState(10);
  const [search, setSearch] = useState("");
  const [issueBusy, setIssueBusy] = useState(false);
  const planOptions = useMemo(() => data.plans.filter((plan) => plan.active), [data.plans]);
  const visibleKeys = data.keys.filter((key) =>
    `${key.planName} ${key.agentName ?? ""} ${key.status} ${key.batchId}`.toLowerCase().includes(search.toLowerCase()),
  );

  async function issue(event: FormEvent) {
    event.preventDefault();
    setIssueBusy(true);
    try {
      await onIssue({ planId, agentId: agentId || null, quantity });
    } catch {
      // The parent displays the API error in the shared feedback banner.
    } finally {
      setIssueBusy(false);
    }
  }

  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>卡密管理</h2><p>由管理员生成并分配卡密；卡密不设置平台售价。</p></div><span className="count-chip">{data.keysTotal} 张卡密</span></div>
      <section className="panel issue-panel">
        <div className="panel-heading"><div><h3>生成卡密批次</h3><p>完整卡密仅在生成成功后展示一次，请及时安全交付给代理。</p></div></div>
        <form className="issue-form" onSubmit={(event) => void issue(event)}>
          <label>授权套餐<select required value={planId} onChange={(event) => setPlanId(event.target.value)}><option value="">选择套餐</option>{planOptions.map((plan) => <option value={plan.id} key={plan.id}>{plan.name} · {formatDuration(plan.durationSeconds)}</option>)}</select></label>
          <label>分配代理<select value={agentId} onChange={(event) => setAgentId(event.target.value)}><option value="">暂不分配</option>{data.agents.filter((agent) => agent.active).map((agent) => <option value={agent.id} key={agent.id}>{agent.name}</option>)}</select></label>
          <label className="quantity-field">数量<input type="number" min={1} max={500} value={quantity} onChange={(event) => setQuantity(Number(event.target.value))} required /></label>
          <button className="primary-button issue-button" disabled={issueBusy || !planId}>{issueBusy ? "正在生成…" : "生成卡密"}</button>
        </form>
      </section>
      <section className="panel table-panel">
        <div className="panel-heading table-heading"><div><h3>卡密记录</h3><p>只显示卡密状态，不保存或展示明文；列表按批次分页</p></div><input className="search-input" placeholder="搜索本页套餐、代理或批次…" value={search} onChange={(event) => setSearch(event.target.value)} /></div>
        {visibleKeys.length === 0 ? <EmptyState text={data.keysTotal ? "本页没有符合条件的卡密" : "还没有卡密，请先生成一个批次"} /> : (
          <div className="table-scroll"><table><thead><tr><th>授权套餐</th><th>分配代理</th><th>状态</th><th>兑换账号</th><th>生成时间</th><th>操作</th></tr></thead><tbody>
            {visibleKeys.map((key) => <tr key={key.id}>
              <td><strong>{key.planName}</strong><small className="sub-cell">批次 {key.batchId.slice(0, 8)}</small></td>
              <td>{key.agentName ?? <span className="muted">未分配</span>}</td><td><StatusPill value={key.status} /></td>
              <td>{key.redeemedBy ?? <span className="muted">—</span>}</td><td>{formatDate(key.createdAt)}</td>
              <td><div className="row-actions">
                {(key.status === "AVAILABLE" || key.status === "ASSIGNED") && !key.agentName && data.agents.some((agent) => agent.active) && <select aria-label="分配代理" defaultValue="" onChange={(event) => { if (event.target.value) onAssign(key.id, event.target.value); }}><option value="">分配</option>{data.agents.filter((agent) => agent.active).map((agent) => <option key={agent.id} value={agent.id}>{agent.name}</option>)}</select>}
                {(key.status === "AVAILABLE" || key.status === "ASSIGNED") && <button className="small-danger" onClick={() => onFreeze(key.id)}>冻结</button>}
              </div></td>
            </tr>)}
          </tbody></table></div>
        )}
        {data.keysTotal > 100 && <Pagination page={page} pageSize={100} total={data.keysTotal} onPage={onPage} />}
      </section>
    </div>
  );
}

function Users({ users, total, page, onPage, onStatus, onUnbind }: { users: User[]; total: number; page: number; onPage: (page: number) => void; onStatus: (id: string, status: User["status"]) => void; onUnbind: (id: string) => void }) {
  const [search, setSearch] = useState("");
  const visible = users.filter((user) => user.loginName.toLowerCase().includes(search.toLowerCase()));
  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>用户管理</h2><p>查看账号、设备绑定和当前授权状态。</p></div><span className="count-chip">{total} 位用户</span></div>
      <section className="panel table-panel">
        <div className="panel-heading table-heading"><div><h3>用户列表</h3><p>设备解绑后，用户必须在新设备重新绑定；支持分页浏览</p></div><input className="search-input" placeholder="搜索本页账号…" value={search} onChange={(event) => setSearch(event.target.value)} /></div>
        {visible.length === 0 ? <EmptyState text="没有符合条件的用户" /> : (
          <div className="table-scroll"><table><thead><tr><th>用户账号</th><th>所属代理</th><th>账号状态</th><th>授权到期</th><th>设备最近在线</th><th>注册时间</th><th>操作</th></tr></thead><tbody>
            {visible.map((user) => <tr key={user.id}>
              <td><div className="user-cell"><div className="mini-avatar">{user.loginName.slice(0, 1).toUpperCase()}</div><strong>{user.loginName}</strong></div></td>
              <td>{user.agentName || "—"}</td><td><StatusPill value={user.status} /></td><td>{formatDate(user.licenseExpiresAt)}</td><td>{formatDate(user.lastSeenAt)}</td><td>{formatDate(user.createdAt)}</td>
              <td><div className="row-actions">
                <select aria-label="设置用户状态" value={user.status} onChange={(event) => onStatus(user.id, event.target.value as User["status"])}>
                  <option value="ACTIVE">正常</option><option value="SUSPENDED">停用</option><option value="CLOSED">关闭</option>
                </select>
                {user.boundAt && <button className="small-danger" onClick={() => onUnbind(user.id)}>解绑设备</button>}
              </div></td>
            </tr>)}
          </tbody></table></div>
        )}
        {total > 100 && <Pagination page={page} pageSize={100} total={total} onPage={onPage} />}
      </section>
    </div>
  );
}

function Agents({ agents, onCreate, onToggle }: { agents: Agent[]; onCreate: (body: { name: string; contactNote: string }) => void; onToggle: (agent: Agent) => void }) {
  const [name, setName] = useState("");
  const [contactNote, setContactNote] = useState("");
  const [accountAgent, setAccountAgent] = useState<Agent | null>(null);
  function submit(event: FormEvent) {
    event.preventDefault();
    onCreate({ name, contactNote });
    setName("");
    setContactNote("");
  }
  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>代理档案</h2><p>为代理开通账号，管理推广链接和客户归属。</p></div><span className="count-chip">{agents.length} 个档案</span></div>
      <section className="panel issue-panel">
        <div className="panel-heading"><div><h3>新增代理档案</h3><p>创建档案后，可为代理设置登录账号。</p></div></div>
        <form className="issue-form agent-form" onSubmit={submit}>
          <label>代理名称<input value={name} onChange={(event) => setName(event.target.value)} maxLength={120} required /></label>
          <label>联系备注<input value={contactNote} onChange={(event) => setContactNote(event.target.value)} maxLength={500} placeholder="手机号或内部备注（选填）" /></label>
          <button className="primary-button issue-button">保存代理档案</button>
        </form>
      </section>
      <section className="panel table-panel">
        <div className="panel-heading"><div><h3>代理列表</h3><p>代理卡密状态可在卡密管理中追踪。</p></div></div>
        {agents.length === 0 ? <EmptyState text="暂无代理档案" /> : (
          <div className="table-scroll"><table><thead><tr><th>代理名称</th><th>联系备注</th><th>状态</th><th>操作</th></tr></thead><tbody>
            {agents.map((agent) => <tr key={agent.id}><td><strong>{agent.name}</strong></td><td>{agent.contactNote || <span className="muted">—</span>}</td><td><StatusPill value={agent.active ? "ACTIVE" : "SUSPENDED"} /></td><td><div className="row-actions"><button className="small-button" onClick={() => setAccountAgent(agent)}>开通 / 重置密码</button><button className={agent.active ? "small-danger" : "small-button"} onClick={() => onToggle(agent)}>{agent.active ? "停用" : "启用"}</button></div></td></tr>)}
          </tbody></table></div>
        )}
      </section>
      {accountAgent && <AgentAccountModal agent={accountAgent} onClose={() => setAccountAgent(null)} />}
    </div>
  );
}

function Plans({ plans, onCreate }: { plans: Plan[]; onCreate: (body: { code: string; name: string; durationSeconds: number; active: boolean }) => void }) {
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [durationDays, setDurationDays] = useState(30);
  function submit(event: FormEvent) {
    event.preventDefault();
    onCreate({ code: code.toUpperCase(), name, durationSeconds: Math.round(durationDays * 86400), active: true });
    setCode("");
    setName("");
  }
  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>套餐管理</h2><p>套餐只定义授权时长，不配置卡密售价。</p></div><span className="count-chip">{plans.length} 个套餐</span></div>
      <section className="panel issue-panel">
        <div className="panel-heading"><div><h3>新增授权套餐</h3><p>周卡、月卡、年卡按天数折算，时长从兑换时或当前到期时间顺延。</p></div></div>
        <form className="issue-form plan-form" onSubmit={submit}>
          <label>套餐代码<input value={code} onChange={(event) => setCode(event.target.value.toUpperCase())} pattern="[A-Z0-9_-]{2,32}" maxLength={32} placeholder="WEEK / MONTH / YEAR" required /></label>
          <label>套餐名称<input value={name} onChange={(event) => setName(event.target.value)} maxLength={80} placeholder="例如：月卡" required /></label>
          <label className="quantity-field">有效天数<input type="number" min={1} max={3650} value={durationDays} onChange={(event) => setDurationDays(Number(event.target.value))} required /></label>
          <button className="primary-button issue-button">创建套餐</button>
        </form>
      </section>
      <section className="plan-grid">
        {plans.length === 0 ? <div className="panel"><EmptyState text="暂无套餐，请先创建" /></div> : plans.map((plan) => (
          <div className="plan-card" key={plan.id}><div className="plan-icon">◷</div><span className="plan-code">{plan.code}</span><h3>{plan.name}</h3><strong>{formatDuration(plan.durationSeconds)}</strong><span className="plan-sub">有效授权时长</span><StatusPill value={plan.active ? "ACTIVE" : "SUSPENDED"} /></div>
        ))}
      </section>
    </div>
  );
}

function Settings({ duration, onSave }: { duration: number; onSave: (seconds: number) => void }) {
  const [days, setDays] = useState(Number((duration / 86400).toFixed(2)));
  useEffect(() => setDays(Number((duration / 86400).toFixed(2))), [duration]);
  function submit(event: FormEvent) {
    event.preventDefault();
    onSave(Math.round(days * 86400));
  }
  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>系统设置</h2><p>调整产品授权和试用的基础策略。</p></div></div>
      <section className="panel settings-panel">
        <div className="setting-icon">◷</div>
        <div className="setting-copy"><h3>新用户试用时长</h3><p>此设置仅影响之后注册的新用户，不会改变已发放的试用期限。</p></div>
        <form className="setting-form" onSubmit={submit}><label>试用天数<input type="number" min={1 / 24} max={365} step="any" value={days} onChange={(event) => setDays(Number(event.target.value))} required /></label><span>天</span><button className="primary-button">保存设置</button></form>
        <div className="setting-footnote">当前设置：{formatDuration(duration)} · 默认试用期为 2 天</div>
      </section>
    </div>
  );
}

function AuditLogs({ logs }: { logs: AuditLog[] }) {
  return (
    <div className="page-content">
      <div className="page-intro"><div><h2>操作审计</h2><p>追踪卡密、代理、设备和账号等高风险管理操作。</p></div><span className="count-chip">最近 {logs.length} 条</span></div>
      <section className="panel table-panel">
        <div className="panel-heading"><div><h3>管理员操作记录</h3><p>审计记录不包含明文卡密、密码或访问令牌。</p></div></div>
        {logs.length === 0 ? <EmptyState text="暂无操作记录" /> : (
          <div className="table-scroll"><table><thead><tr><th>操作时间</th><th>管理员</th><th>操作</th><th>目标</th><th>详情</th></tr></thead><tbody>
            {logs.map((log) => <tr key={log.id}><td>{formatDate(log.createdAt)}</td><td><strong>{log.actorLoginName}</strong></td><td><StatusPill value={log.action} /></td><td>{log.targetType} · {log.targetId.slice(0, 12)}</td><td><code className="audit-details">{log.details}</code></td></tr>)}
          </tbody></table></div>
        )}
      </section>
    </div>
  );
}

function KeyReveal({ batch, onClose }: { batch: CreatedKeys; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  const [copyError, setCopyError] = useState("");
  const keyText = batch.keys.join("\n");
  async function copy() {
    setCopyError("");
    try {
      await navigator.clipboard.writeText(keyText);
      setCopied(true);
    } catch {
      setCopyError("无法访问剪贴板，请手动选择并复制卡密。");
    }
  }
  function download() {
    const blob = new Blob([keyText], { type: "text/plain;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = `autocall-keys-${batch.batchId.slice(0, 8)}.txt`;
    anchor.click();
    URL.revokeObjectURL(url);
  }
  return (
    <div className="modal-backdrop" role="presentation">
      <div className="modal key-modal" role="dialog" aria-modal="true" aria-labelledby="key-modal-title">
        <div className="modal-top"><div className="success-mark">✓</div><button className="icon-close" onClick={onClose} aria-label="关闭">×</button></div>
        <h2 id="key-modal-title">卡密批次已生成</h2>
        <p className="modal-description">完整卡密只在本次显示，关闭后无法再次查看。请立即下载并通过安全渠道交付给代理。</p>
        <div className="batch-meta">批次号 <strong>{batch.batchId}</strong><span>{batch.keys.length} 张</span></div>
        <textarea readOnly value={keyText} rows={Math.min(10, Math.max(4, batch.keys.length))} aria-label="本次生成的卡密" />
        {copyError && <div className="inline-error">{copyError}</div>}
        <div className="modal-actions"><button className="secondary-button" onClick={() => void copy()}>{copied ? "已复制" : "复制卡密"}</button><button className="primary-button" onClick={download}>下载卡密文件</button></div>
        <div className="warning-note">安全提醒：系统只保存卡密摘要，不会再次显示完整卡密。</div>
      </div>
    </div>
  );
}

function StatusPill({ value }: { value: string }) {
  const labels: Record<string, string> = {
    ACTIVE: "正常", AVAILABLE: "未分配", ASSIGNED: "已分配", REDEEMED: "已兑换",
    FROZEN: "已冻结", EXPIRED: "已过期", SUSPENDED: "已停用", CLOSED: "已关闭",
  };
  const kind = value === "ACTIVE" || value === "AVAILABLE" ? "good" :
    value === "REDEEMED" || value === "ASSIGNED" ? "info" :
      value === "SUSPENDED" || value === "FROZEN" || value === "CLOSED" || value === "EXPIRED" ? "warn" : "neutral";
  return <span className={`status-pill ${kind}`}><i />{labels[value] ?? value}</span>;
}

function EmptyState({ text }: { text: string }) {
  return <div className="empty-state"><div className="empty-icon">⌑</div><span>{text}</span></div>;
}

function Pagination({ page, pageSize, total, onPage }: { page: number; pageSize: number; total: number; onPage: (page: number) => void }) {
  const pages = Math.ceil(total / pageSize);
  return (
    <div className="pagination">
      <span>第 {page + 1} / {pages} 页 · 共 {total} 条</span>
      <div>
        <button disabled={page === 0} onClick={() => onPage(page - 1)}>上一页</button>
        <button disabled={page + 1 >= pages} onClick={() => onPage(page + 1)}>下一页</button>
      </div>
    </div>
  );
}

function sectionTitle(section: Section) {
  return section === "overview" ? "运营总览" : sections.find((item) => item.id === section)?.title ?? "";
}

function formatDate(value: string | null): string {
  if (!value) return "—";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "—" : date.toLocaleString("zh-CN", { dateStyle: "medium", timeStyle: "short" });
}

function formatDuration(seconds: number): string {
  if (seconds % 86400 === 0) return `${seconds / 86400} 天`;
  if (seconds % 3600 === 0) return `${seconds / 3600} 小时`;
  return `${Math.round(seconds / 3600)} 小时`;
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : "操作失败，请稍后重试。";
}


type AppRelease = { versionCode: number; versionName: string; downloadUrl: string; releaseNotes: string; publishedAt: string };
function Releases() {
  const [items, setItems] = useState<AppRelease[]>([]);
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [url, setUrl] = useState("");
  const [notes, setNotes] = useState("");
  const [message, setMessage] = useState<{ text: string; error: boolean } | null>(null);
  const [saving, setSaving] = useState(false);
  const [loading, setLoading] = useState(true);
  const load = useCallback(async () => {
    try { setItems(await api<AppRelease[]>("/admin/app-releases")); }
    catch (e) { setMessage({ text: errorMessage(e), error: true }); }
    finally { setLoading(false); }
  }, []);
  useEffect(() => { void load(); }, [load]);
  async function submit(e: FormEvent) {
    e.preventDefault(); setSaving(true); setMessage(null);
    try {
      await post("/admin/app-releases", { versionCode: Number(code), versionName: name, downloadUrl: url, releaseNotes: notes });
      setMessage({ text: "发布成功，客户端现在可以检测到新版本。", error: false });
      setCode(""); setName(""); setUrl(""); setNotes(""); await load();
    } catch (err) { setMessage({ text: errorMessage(err), error: true }); }
    finally { setSaving(false); }
  }
  const latest = items[0];
  return (
    <div className="page-content release-page">
      <div className="page-intro release-intro"><div><span className="release-eyebrow">APP RELEASES</span><h2>版本发布</h2><p>管理客户端更新，发布后用户即可检测到新版本。</p></div><div className="release-count"><span>已发布</span><strong>{loading ? "—" : items.length}</strong><span>个版本</span></div></div>
      {message && <div className={`release-feedback ${message.error ? "error" : "success"}`} role="status"><span>{message.error ? "!" : "✓"}</span>{message.text}<button type="button" onClick={() => setMessage(null)} aria-label="关闭提示">×</button></div>}
      <div className="release-layout">
        <section className="panel release-form-panel">
          <div className="release-panel-header"><div className="release-heading-icon" aria-hidden="true">↑</div><div><h3>发布新版本</h3><p>填写 APK 信息，发布后将立即向客户端提供更新。</p></div></div>
          <form onSubmit={submit} className="release-form">
            <div className="release-fields-row"><label className="release-field"><span>版本名称 <b>*</b></span><input required maxLength={80} value={name} onChange={e => setName(e.target.value)} placeholder="例如 1.0.3" /><small>用户看到的版本名称</small></label><label className="release-field"><span>版本号 <b>*</b></span><input type="number" min="1" max="2100000000" step="1" required value={code} onChange={e => setCode(e.target.value)} placeholder="例如 4" /><small>与 APK 的 versionCode 保持一致</small></label></div>
            <label className="release-field"><span>APK 下载直链 <b>*</b></span><div className="release-url-input"><span aria-hidden="true">↗</span><input type="url" required maxLength={2048} value={url} onChange={e => setUrl(e.target.value)} placeholder="https://example.com/app-release.apk" /></div><small>使用可直接下载 APK 的 HTTPS 地址</small></label>
            <label className="release-field"><span>更新说明 <em>选填</em></span><textarea maxLength={5000} rows={5} value={notes} onChange={e => setNotes(e.target.value)} placeholder={"告诉用户本次更新了什么…\n例如：修复已知问题，优化使用体验"} /><small className="release-char-count">{notes.length} / 5000</small></label>
            <div className="release-form-footer"><p><span aria-hidden="true">ⓘ</span> 请确认 APK 的包名和签名与已安装版本一致，版本号高于已发布版本。</p><button className="primary-button release-submit" disabled={saving}>{saving ? "发布中…" : "发布版本"}<span aria-hidden="true">→</span></button></div>
          </form>
        </section>
        <aside className="release-side"><section className="release-current"><div className="release-current-top"><span className="release-current-icon" aria-hidden="true">↗</span><span className="release-current-tag">当前发布</span></div><p>最新版本</p><strong>{loading ? "加载中…" : latest ? latest.versionName : "暂无版本"}</strong><div className="release-current-bottom">{latest ? `版本号 ${latest.versionCode} · ${formatDate(latest.publishedAt)}` : "发布后将在这里显示"}</div></section>
          <section className="panel release-guide"><h3>发布前检查</h3><p>确保用户能够顺利完成更新</p><div><span>01</span><p><strong>准备安装包</strong><small>使用与原应用相同的包名和签名。</small></p></div><div><span>02</span><p><strong>确认下载地址</strong><small>链接需要能够直接下载 APK。</small></p></div><div><span>03</span><p><strong>核对版本号</strong><small>与 APK 一致，并高于已发布版本。</small></p></div></section></aside>
      </div>
      <section className="panel release-history"><div className="release-history-header"><div><h3>发布记录</h3><p>查看已发布的版本及下载地址</p></div><span>{items.length} 条记录</span></div>
        {loading ? <div className="release-empty">正在加载发布记录…</div> : items.length === 0 ? <div className="release-empty"><div aria-hidden="true">↥</div><strong>还没有发布记录</strong><p>发布第一个版本后，记录会显示在这里。</p></div> : <div className="table-scroll"><table className="release-table"><thead><tr><th>版本信息</th><th>APK 下载地址</th><th>发布时间</th><th>状态</th></tr></thead><tbody>{items.map((item, index) => <tr key={item.versionCode}><td><div className="release-version-cell"><span className="release-version-icon">↓</span><div><strong>{item.versionName}</strong><small>Version code · {item.versionCode}</small></div></div></td><td><a href={item.downloadUrl} target="_blank" rel="noreferrer" title={item.downloadUrl} className="release-link">{item.downloadUrl}</a></td><td>{formatDate(item.publishedAt)}</td><td>{index === 0 ? <span className="release-status"><i />最新版本</span> : <span className="release-previous">已发布</span>}</td></tr>)}</tbody></table></div>}
      </section>
    </div>
  );
}

function AgentAccountModal({ agent, onClose }: { agent: Agent; onClose: () => void }) {
  const [login, setLogin] = useState("");
  const [hasAccount, setHasAccount] = useState(false);
  const [loading, setLoading] = useState(true);
  const [temporary, setTemporary] = useState("");
  const [message, setMessage] = useState("");
  const [saving, setSaving] = useState(false);
  useEffect(() => { void api<{ loginName: string | null }>(`/admin/agents/${agent.id}/account`).then(x => { setLogin(x.loginName ?? ""); setHasAccount(!!x.loginName); }).catch(e => setMessage(errorMessage(e))).finally(() => setLoading(false)); }, [agent.id]);
  async function save(e: FormEvent) {
    e.preventDefault(); setSaving(true); setMessage("");
    try {
      const result = hasAccount
        ? await post<{ loginName: string; temporaryPassword: string }>(`/admin/agents/${agent.id}/reset-password`)
        : await post<{ loginName: string; temporaryPassword: string }>(`/admin/agents/${agent.id}/account`, { loginName: login });
      setLogin(result.loginName); setHasAccount(true); setTemporary(result.temporaryPassword);
    } catch (e) { setMessage(errorMessage(e)); } finally { setSaving(false); }
  }
  return <div className="modal-backdrop"><div className="modal agent-account-modal" role="dialog" aria-modal="true" aria-labelledby="agent-account-title"><div className="modal-top"><h2 id="agent-account-title">{hasAccount ? "重置代理密码" : "开通代理账号"}</h2><button className="icon-close" onClick={onClose} aria-label="关闭">×</button></div><p className="modal-description">代理：{agent.name}。{hasAccount ? "重置后，旧密码及所有已登录会话将失效。" : "系统会生成独立初始密码，代理首次登录须修改。"}</p>
    {temporary ? <div className="portal-form"><div className="credential-reveal"><span>登录账号</span><strong>{login}</strong><span>初始密码（仅显示本次）</span><strong className="credential-password">{temporary}</strong><p>请将账号和初始密码安全交给代理。关闭后无法再次查看，可重新重置。</p></div><p>代理登录地址：{window.location.origin}/agent</p><button className="primary-button" onClick={onClose}>已保存，关闭</button></div> : <form onSubmit={save} className="portal-form"><label>登录账号<input required minLength={3} maxLength={80} value={login} onChange={e => setLogin(e.target.value)} readOnly={hasAccount} /></label><p>代理登录地址：{window.location.origin}/agent</p>{message && <div role="status" className="portal-message">{message}</div>}<button className="primary-button" disabled={saving || loading}>{loading ? "加载中…" : saving ? "处理中…" : hasAccount ? "重置并生成初始密码" : "开通并生成初始密码"}</button></form>}
  </div></div>;
}

async function portalApi<T>(path: string, options: RequestInit = {}, token?: string): Promise<T> {
  const headers = new Headers(options.headers); if (options.body) headers.set("Content-Type", "application/json"); if (token) headers.set("Authorization", `Bearer ${token}`);
  const response = await fetch(`/api/v1${path}`, { ...options, headers });
  const json = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(json.message || `请求失败 (${response.status})`);
  return json as T;
}
const portalPost = <T,>(path: string, data: unknown) => portalApi<T>(path, { method: "POST", body: JSON.stringify(data) });

type AgentProfile = { id: string; name: string; userCount: number; mustChangePassword: boolean };
type AgentUser = { loginName: string; createdAt: string; bound: boolean };
function AgentPortal() {
  const [token, setToken] = useState(() => sessionStorage.getItem("autocall-agent-token") || "");
  const [login, setLogin] = useState(""); const [password, setPassword] = useState(""); const [message, setMessage] = useState(""); const [busy, setBusy] = useState(false);
  const [profile, setProfile] = useState<AgentProfile | null>(null);
  const [users, setUsers] = useState<AgentUser[]>([]);
  const [currentPassword, setCurrentPassword] = useState(""); const [newPassword, setNewPassword] = useState(""); const [confirm, setConfirm] = useState("");
  useEffect(() => {
    if (!token) return;
    let cancelled = false;
    async function load() {
      try {
        const p = await portalApi<AgentProfile>("/agent/me", {}, token);
        if (cancelled) return;
        setProfile(p);
        if (!p.mustChangePassword) {
          const u = await portalApi<AgentUser[]>("/agent/users", {}, token);
          if (!cancelled) setUsers(u);
        }
      } catch (e) { if (!cancelled) { setMessage(errorMessage(e)); sessionStorage.removeItem("autocall-agent-token"); setToken(""); setProfile(null); } }
    }
    void load(); return () => { cancelled = true; };
  }, [token]);
  async function signIn(e: FormEvent) { e.preventDefault(); setBusy(true); setMessage(""); try { const result = await portalPost<{ accessToken: string }>("/agent/auth/login", { loginName: login, password }); sessionStorage.setItem("autocall-agent-token", result.accessToken); setToken(result.accessToken); setPassword(""); } catch (e) { setMessage(errorMessage(e)); } finally { setBusy(false); } }
  function signOut() { sessionStorage.removeItem("autocall-agent-token"); setToken(""); setProfile(null); setUsers([]); setCurrentPassword(""); setNewPassword(""); setConfirm(""); setMessage(""); }
  async function changePassword(e: FormEvent) {
    e.preventDefault();
    if (newPassword !== confirm) { setMessage("两次输入的新密码不一致。"); return; }
    setBusy(true); setMessage("");
    try {
      await portalApi("/agent/change-password", { method: "POST", body: JSON.stringify({ currentPassword, newPassword }) }, token);
      setCurrentPassword(""); setNewPassword(""); setConfirm("");
      const [p, u] = await Promise.all([portalApi<AgentProfile>("/agent/me", {}, token), portalApi<AgentUser[]>("/agent/users", {}, token)]);
      setProfile(p); setUsers(u); setMessage("密码修改成功。");
    } catch (e) { setMessage(errorMessage(e)); } finally { setBusy(false); }
  }
  const link = profile ? `${window.location.origin}/register?agent=${encodeURIComponent(profile.id)}` : "";
  if (!token) return <div className="portal-shell"><div className="portal-card portal-login"><div className="brand-mark">A</div><span className="release-eyebrow">AUTOCALL PARTNER</span><h1>代理登录</h1><p>登录后获取推广链接并查看注册用户</p><form className="portal-form" onSubmit={signIn}><label>账号<input required value={login} onChange={e => setLogin(e.target.value)} /></label><label>密码<input required type="password" value={password} onChange={e => setPassword(e.target.value)} /></label>{message && <div className="portal-message" role="alert">{message}</div>}<button className="primary-button" disabled={busy}>{busy ? "登录中…" : "登录"}</button></form></div></div>;
  if (!profile) return <div className="portal-shell"><div className="portal-card portal-login">正在加载代理信息…</div></div>;
  if (profile.mustChangePassword) return <div className="portal-shell"><div className="portal-card portal-login"><div className="brand-mark">A</div><span className="release-eyebrow">ACCOUNT SECURITY</span><h1>请先修改初始密码</h1><p>为保护账号，请先设置新密码，再使用代理工作台。</p><form className="portal-form" onSubmit={changePassword}><label>当前初始密码<input required type="password" autoComplete="current-password" value={currentPassword} onChange={e => setCurrentPassword(e.target.value)} /></label><label>新密码<input required type="password" minLength={8} maxLength={72} autoComplete="new-password" value={newPassword} onChange={e => setNewPassword(e.target.value)} placeholder="至少 8 位" /></label><label>确认新密码<input required type="password" autoComplete="new-password" value={confirm} onChange={e => setConfirm(e.target.value)} /></label>{message && <div className="portal-message" role="alert">{message}</div>}<button className="primary-button" disabled={busy}>{busy ? "保存中…" : "修改密码并继续"}</button><button type="button" className="secondary-button" onClick={signOut}>退出登录</button></form></div></div>;
  return <div className="portal-shell portal-dashboard"><div className="portal-dashboard-inner"><header><div><span className="release-eyebrow">AUTOCALL PARTNER</span><h1>代理工作台</h1><p>欢迎，{profile.name}</p></div><button className="secondary-button" onClick={signOut}>退出登录</button></header><section className="portal-hero"><div><span>您的专属推广链接</span><h2>分享链接，邀请用户注册</h2><p>用户通过此链接注册后，将自动关联到您的代理账号。</p></div><strong>{profile.userCount}<small>位注册用户</small></strong></section><section className="portal-card portal-link"><h3>推广链接</h3><p>将链接发送给用户，用户注册后即可下载 App。</p><div><input readOnly value={link} aria-label="推广链接" /><button className="primary-button" onClick={() => { void navigator.clipboard.writeText(link).then(() => setMessage("链接已复制"), () => setMessage("复制失败，请手动选择链接复制。")); }}>复制链接</button></div>{message && <p role="status">{message}</p>}</section><section className="portal-card portal-users"><h3>注册用户</h3><p>显示最近 200 位通过您的链接注册的用户</p>{users.length === 0 ? <div className="release-empty">暂无注册用户</div> : <div className="table-scroll"><table><thead><tr><th>用户账号</th><th>注册时间</th><th>设备状态</th></tr></thead><tbody>{users.map(u => <tr key={u.loginName}><td><strong>{u.loginName}</strong></td><td>{formatDate(u.createdAt)}</td><td>{u.bound ? "已绑定" : "待首次登录"}</td></tr>)}</tbody></table></div>}</section></div></div>;
}

function ReferralRegistration() {
  const agentId = new URLSearchParams(window.location.search).get("agent") || "";
  const [agent, setAgent] = useState(""); const [login, setLogin] = useState(""); const [password, setPassword] = useState(""); const [confirm, setConfirm] = useState(""); const [message, setMessage] = useState(""); const [busy, setBusy] = useState(false); const [done, setDone] = useState(false);
  const [downloadUrl, setDownloadUrl] = useState("");
  useEffect(() => { if (!agentId) { setMessage("推广链接无效，请联系代理获取正确链接。"); return; } portalApi<{ agentName: string }>(`/referral/${encodeURIComponent(agentId)}`).then(x => setAgent(x.agentName)).catch(() => setMessage("推广链接无效或已停用，请联系代理。")); portalApi<{ release?: { downloadUrl: string } }>("/app-release").then(x => setDownloadUrl(x.release?.downloadUrl || "")).catch(() => {}); }, [agentId]);
  async function submit(e: FormEvent) { e.preventDefault(); if (password !== confirm) { setMessage("两次输入的密码不一致。"); return; } setBusy(true); setMessage(""); try { await portalPost("/auth/referral-register", { agentId, loginName: login, password }); setPassword(""); setConfirm(""); setDone(true); } catch (e) { setMessage(errorMessage(e)); } finally { setBusy(false); } }
  return <div className="portal-shell"><div className="portal-card portal-login"><div className="brand-mark">A</div><span className="release-eyebrow">WELCOME TO AUTOCALL</span>{done ? <><h1>注册成功</h1><p>账号 {login} 已注册。下载 App 后使用该账号和密码登录，首次登录将绑定当前设备并开始试用。</p>{downloadUrl ? <a className="primary-button portal-download" href={downloadUrl}>下载 Android 版</a> : <div className="portal-message">暂未发布下载地址，请联系代理获取安装包。</div>}</> : <><h1>创建账号</h1><p>{agent ? `由 ${agent} 邀请加入 AutoCall` : "通过代理邀请注册 AutoCall"}</p><form className="portal-form" onSubmit={submit}><label>账号<input required minLength={3} maxLength={80} pattern="[A-Za-z0-9._@+\-]+" autoComplete="username" value={login} onChange={e => setLogin(e.target.value)} placeholder="3–80 位字母、数字或常用符号" /></label><label>密码<input required type="password" minLength={8} maxLength={72} autoComplete="new-password" value={password} onChange={e => setPassword(e.target.value)} placeholder="至少 8 位" /></label><label>确认密码<input required type="password" autoComplete="new-password" value={confirm} onChange={e => setConfirm(e.target.value)} /></label>{message && <div className="portal-message" role="alert">{message}</div>}<button className="primary-button" disabled={busy || !agent}>{busy ? "注册中…" : "注册并继续"}</button></form></>}</div></div>;
}
