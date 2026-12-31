export type Agent = {
  id: string;
  name: string;
  contactNote: string | null;
  active: boolean;
};

export type Plan = {
  id: string;
  code: string;
  name: string;
  durationSeconds: number;
  active: boolean;
};

export type LicenseKey = {
  id: string;
  planName: string;
  agentName: string | null;
  status: "AVAILABLE" | "ASSIGNED" | "REDEEMED" | "FROZEN" | "EXPIRED";
  redeemedBy: string | null;
  redeemedAt: string | null;
  batchId: string;
  createdAt: string;
};

export type User = {
  id: string;
  loginName: string;
  agentName?: string | null;
  status: "ACTIVE" | "SUSPENDED" | "CLOSED";
  boundAt: string | null;
  lastSeenAt: string | null;
  licenseExpiresAt: string | null;
  createdAt: string;
};

export type AuditLog = {
  id: string;
  actorLoginName: string;
  action: string;
  targetType: string;
  targetId: string;
  details: string;
  createdAt: string;
};

export type PageResponse<T> = {
  items: T[];
  page: number;
  pageSize: number;
  total: number;
};

const TOKEN_KEY = "autocall-admin-token";

export function getToken(): string | null {
  return sessionStorage.getItem(TOKEN_KEY);
}

export function setToken(token: string | null): void {
  if (token) sessionStorage.setItem(TOKEN_KEY, token);
  else sessionStorage.removeItem(TOKEN_KEY);
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body) headers.set("Content-Type", "application/json");
  const token = getToken();
  if (token) headers.set("Authorization", `Bearer ${token}`);

  const response = await fetch(`/api/v1${path}`, { ...init, headers });
  if (!response.ok) {
    if (response.status === 401 && path !== "/admin/auth/login") setToken(null);
    const body = (await response.json().catch(() => null)) as
      | { message?: string; code?: string }
      | null;
    throw new Error(body?.message ?? `请求失败 (${response.status})`);
  }
  if (response.status === 204) return undefined as T;
  return (await response.json()) as T;
}

export function post<T>(path: string, body?: unknown): Promise<T> {
  return api<T>(path, {
    method: "POST",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export function patch<T>(path: string, body: unknown): Promise<T> {
  return api<T>(path, { method: "PATCH", body: JSON.stringify(body) });
}

export function put<T>(path: string, body: unknown): Promise<T> {
  return api<T>(path, { method: "PUT", body: JSON.stringify(body) });
}
