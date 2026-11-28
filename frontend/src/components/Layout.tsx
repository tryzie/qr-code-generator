import { ReactNode, useState } from 'react';
import { NavLink, Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { Loading } from './ui';
import { dateOnly } from '../utils/format';

const linkCls = ({ isActive }: { isActive: boolean }) =>
  `block rounded-md px-3 py-1.5 text-[14px] ${isActive ? 'bg-white/10 text-white font-semibold' : 'text-white/70 hover:text-white'}`;

export function Logo({ light }: { light?: boolean }) {
  return (
    <span className={`inline-flex items-center gap-2 font-display text-[19px] font-extrabold ${light ? 'text-white' : 'text-ink'}`}>
      <svg width="22" height="22" viewBox="0 0 32 32" aria-hidden><rect width="32" height="32" rx="7" fill={light ? '#F4F5F7' : '#17162A'} /><rect x="7" y="7" width="7" height="7" rx="1.5" fill={light ? '#17162A' : '#F4F5F7'} /><rect x="18" y="7" width="7" height="7" rx="1.5" fill={light ? '#17162A' : '#F4F5F7'} /><rect x="7" y="18" width="7" height="7" rx="1.5" fill={light ? '#17162A' : '#F4F5F7'} /><circle cx="21.5" cy="21.5" r="3.5" fill="#F2A20C" /></svg>
      EventDrop
    </span>
  );
}

export default function Layout() {
  const { user, loading, isAdmin, logout } = useAuth();
  const location = useLocation();
  const [open, setOpen] = useState(false);
  if (loading) return <Loading />;
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname }} />;

  const nav: ReactNode = (
    <nav className="space-y-0.5" onClick={() => setOpen(false)}>
      <NavLink to="/events" className={linkCls}>Events</NavLink>
      <NavLink to="/storage" className={linkCls}>Cloud storage</NavLink>
      <NavLink to="/account" className={linkCls}>Account</NavLink>
      {isAdmin && (
        <>
          <p className="px-3 pb-1 pt-5 text-[12px] text-white/45">Administration</p>
          <NavLink to="/admin/hosts" className={linkCls}>Hosts</NavLink>
          <NavLink to="/admin/plans" className={linkCls}>Plans</NavLink>
          <NavLink to="/admin/integrations" className={linkCls}>Integrations</NavLink>
        </>
      )}
    </nav>
  );

  return (
    <div className="min-h-screen lg:flex">
      <aside className="bg-ink text-white lg:fixed lg:inset-y-0 lg:w-60 lg:flex lg:flex-col">
        <div className="flex items-center justify-between px-5 py-4">
          <Logo light />
          <button type="button" className="lg:hidden rounded px-2 py-1 text-white/80" onClick={() => setOpen(!open)} aria-expanded={open}>Menu</button>
        </div>
        <div className={`${open ? 'block' : 'hidden'} px-2 pb-4 lg:block lg:flex-1`}>{nav}</div>
        <div className={`${open ? 'block' : 'hidden'} border-t border-white/10 px-5 py-4 text-[13px] lg:block`}>
          <p className="font-semibold">{user.full_name}</p>
          <p className="truncate text-white/60">{user.email}</p>
          {user.account_valid_until && <p className="mt-1 text-white/60">Account until {dateOnly(user.account_valid_until)}</p>}
          <button type="button" onClick={logout} className="mt-2 text-white/80 underline underline-offset-2 hover:text-white">Log out</button>
        </div>
      </aside>
      <main className="flex-1 lg:ml-60">
        <div className="mx-auto max-w-6xl px-4 py-6 sm:px-8 sm:py-8"><Outlet /></div>
      </main>
    </div>
  );
}

export function PageHeader({ title, children, sub }: { title: ReactNode; children?: ReactNode; sub?: ReactNode }) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-3">
      <div className="min-w-0">
        <h1 className="text-[28px] font-extrabold sm:text-[34px]">{title}</h1>
        {sub && <div className="mt-1 text-ink-soft">{sub}</div>}
      </div>
      {children && <div className="flex flex-wrap gap-2">{children}</div>}
    </div>
  );
}
