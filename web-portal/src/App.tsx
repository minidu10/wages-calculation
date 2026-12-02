import { useAuth } from 'react-oidc-context'
import { Navigate, NavLink, Route, Routes } from 'react-router'
import { navFor, rolesFromAccessToken } from './lib/roles'
import { PlacesPage } from './pages/PlacesPage'
import { EmployeesPage } from './pages/EmployeesPage'
import { VehiclesPage } from './pages/VehiclesPage'
import { HolidaysPage } from './pages/HolidaysPage'
import { RatesPage } from './pages/RatesPage'

export function App() {
  const auth = useAuth()

  if (auth.isLoading) return <div className="center muted">Loading…</div>
  if (auth.error) {
    return (
      <div className="center">
        <p className="error">Sign-in failed: {auth.error.message}</p>
        <button onClick={() => void auth.signinRedirect()}>Try again</button>
      </div>
    )
  }
  if (!auth.isAuthenticated) {
    return (
      <div className="center login">
        <h1>Payroll — Head Office</h1>
        <p className="muted">Sign in with your company account. Head Office roles require an authenticator app code.</p>
        <button className="primary" onClick={() => void auth.signinRedirect()}>
          Sign in
        </button>
      </div>
    )
  }

  const roles = rolesFromAccessToken(auth.user?.access_token)
  const nav = navFor(roles)
  const username = (auth.user?.profile.preferred_username as string | undefined) ?? 'user'

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="brand">Payroll</div>
        <nav>
          {nav.map((item) => (
            <NavLink key={item.path} to={item.path}>
              {item.label}
            </NavLink>
          ))}
        </nav>
        <div className="who">
          <div>{username}</div>
          <small className="muted">{roles.join(', ') || 'no payroll role'}</small>
          <button className="link" onClick={() => void auth.signoutRedirect()}>
            Sign out
          </button>
        </div>
      </aside>
      <main className="content">
        <Routes>
          <Route path="/places" element={<PlacesPage roles={roles} />} />
          <Route path="/employees" element={<EmployeesPage roles={roles} />} />
          <Route path="/vehicles" element={<VehiclesPage roles={roles} />} />
          <Route path="/holidays" element={<HolidaysPage roles={roles} />} />
          <Route path="/rates" element={<RatesPage roles={roles} username={username} />} />
          <Route path="*" element={<Navigate to={nav[0]?.path ?? '/places'} replace />} />
        </Routes>
      </main>
    </div>
  )
}
