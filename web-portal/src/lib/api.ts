import { useAuth } from 'react-oidc-context'
import { useMemo } from 'react'

/** Error carrying the API's RFC 9457 problem detail text (safe to show to users). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
  }
}

async function request<T>(token: string | undefined, method: string, path: string, body?: unknown): Promise<T> {
  const res = await fetch(path, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    let detail = res.statusText
    try {
      const problem = await res.json()
      detail = problem.detail ?? problem.title ?? detail
    } catch {
      /* non-JSON error body */
    }
    if (res.status === 401) detail = 'Your session has expired. Please sign in again.'
    if (res.status === 403 && !detail) detail = 'You are not allowed to do this.'
    throw new ApiError(res.status, detail || `Request failed (${res.status})`)
  }
  return res.status === 204 ? (undefined as T) : ((await res.json()) as T)
}

export function useApi() {
  const auth = useAuth()
  const token = auth.user?.access_token
  return useMemo(
    () => ({
      get: <T,>(path: string) => request<T>(token, 'GET', path),
      post: <T,>(path: string, body?: unknown) => request<T>(token, 'POST', path, body ?? {}),
      put: <T,>(path: string, body: unknown) => request<T>(token, 'PUT', path, body),
      del: (path: string) => request<void>(token, 'DELETE', path),
    }),
    [token],
  )
}

export type Api = ReturnType<typeof useApi>
