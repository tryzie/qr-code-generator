import { ReactNode, createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';

type Variant = 'primary' | 'secondary' | 'ghost' | 'danger';
const VARIANTS: Record<Variant, string> = {
  primary: 'bg-teal text-white hover:bg-teal-dark disabled:bg-teal/50',
  secondary: 'bg-paper-raised text-ink border border-line hover:border-ink-faint disabled:text-ink-faint',
  ghost: 'text-ink-soft hover:bg-paper-sunk hover:text-ink',
  danger: 'bg-danger text-white hover:bg-danger/90 disabled:bg-danger/50',
};

export function Button({ variant = 'secondary', size = 'md', busy, className = '', children, ...rest }:
  React.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; size?: 'sm' | 'md'; busy?: boolean }) {
  return (
    <button
      type="button"
      className={`inline-flex items-center justify-center gap-2 rounded-md font-medium transition-colors disabled:cursor-not-allowed
        ${size === 'sm' ? 'px-2.5 py-1 text-[13px]' : 'px-4 py-2'} ${VARIANTS[variant]} ${className}`}
      disabled={busy || rest.disabled}
      {...rest}
    >
      {busy && <Spinner small />}
      {children}
    </button>
  );
}

export function Spinner({ small }: { small?: boolean }) {
  return <span aria-hidden className={`inline-block animate-spin rounded-full border-2 border-current border-r-transparent ${small ? 'h-3.5 w-3.5' : 'h-6 w-6'}`} />;
}

export function Loading({ label = 'Loading' }: { label?: string }) {
  return <div className="flex items-center gap-3 py-16 justify-center text-ink-soft" role="status"><Spinner /> {label}</div>;
}

export function Field({ label, hint, children, error }: { label: string; hint?: ReactNode; children: ReactNode; error?: string | null }) {
  return (
    <label className="block">
      <span className="mb-1 block text-[13px] font-semibold text-ink">{label}</span>
      {children}
      {hint && !error && <span className="mt-1 block text-[13px] text-ink-soft">{hint}</span>}
      {error && <span className="mt-1 block text-[13px] text-danger">{error}</span>}
    </label>
  );
}

export function Toggle({ checked, onChange, label, hint, disabled }:
  { checked: boolean; onChange: (v: boolean) => void; label: string; hint?: ReactNode; disabled?: boolean }) {
  return (
    <label className={`flex items-start gap-3 py-1.5 ${disabled ? 'opacity-50' : 'cursor-pointer'}`}>
      <button
        type="button" role="switch" aria-checked={checked} disabled={disabled}
        onClick={() => onChange(!checked)}
        className={`relative mt-0.5 h-5 w-9 shrink-0 rounded-full transition-colors ${checked ? 'bg-teal' : 'bg-line'}`}
      >
        <span className={`absolute top-0.5 h-4 w-4 rounded-full bg-white shadow transition-all ${checked ? 'left-[18px]' : 'left-0.5'}`} />
      </button>
      <span>
        <span className="block text-[14px] font-medium">{label}</span>
        {hint && <span className="block text-[13px] text-ink-soft">{hint}</span>}
      </span>
    </label>
  );
}

export function Choice<T extends string>({ value, options, onChange, name }:
  { value: T; options: { value: T; label: string; hint?: string; disabled?: boolean }[]; onChange: (v: T) => void; name: string }) {
  return (
    <div className="grid gap-2 sm:grid-cols-3" role="radiogroup" aria-label={name}>
      {options.map((o) => (
        <button
          key={o.value} type="button" role="radio" aria-checked={value === o.value} disabled={o.disabled}
          onClick={() => onChange(o.value)}
          className={`rounded-md border px-3 py-2 text-left transition-colors disabled:opacity-40
            ${value === o.value ? 'border-teal bg-teal-tint' : 'border-line bg-paper-raised hover:border-ink-faint'}`}
        >
          <span className="block text-[14px] font-semibold">{o.label}</span>
          {o.hint && <span className="block text-[12.5px] leading-snug text-ink-soft">{o.hint}</span>}
        </button>
      ))}
    </div>
  );
}

const PILL: Record<string, string> = {
  ACTIVE: 'bg-teal-tint text-teal-dark', APPROVED: 'bg-teal-tint text-teal-dark', SYNCED: 'bg-teal-tint text-teal-dark', DELIVERED: 'bg-teal-tint text-teal-dark',
  PENDING: 'bg-safelight-tint text-safelight-ink', DRAFT: 'bg-safelight-tint text-safelight-ink', NOT_YET_VALID: 'bg-safelight-tint text-safelight-ink', PENDING_VERIFICATION: 'bg-safelight-tint text-safelight-ink',
  REJECTED: 'bg-danger-tint text-danger', EXPIRED: 'bg-danger-tint text-danger', FAILED: 'bg-danger-tint text-danger', BLOCKED: 'bg-danger-tint text-danger', SUSPENDED: 'bg-danger-tint text-danger',
};
const PILL_LABEL: Record<string, string> = { NOT_YET_VALID: 'Not started', PENDING_VERIFICATION: 'Unverified', LOCAL: 'On server' };

export function Pill({ status }: { status: string }) {
  const label = PILL_LABEL[status] ?? status.charAt(0) + status.slice(1).toLowerCase().replace(/_/g, ' ');
  return <span className={`inline-block whitespace-nowrap rounded px-1.5 py-0.5 text-[12px] font-semibold ${PILL[status] ?? 'bg-paper-sunk text-ink-soft'}`}>{label}</span>;
}

export function Modal({ title, open, onClose, children, footer, wide }:
  { title: string; open: boolean; onClose: () => void; children: ReactNode; footer?: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    ref.current?.querySelector<HTMLElement>('input, select, textarea, button')?.focus();
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);
  if (!open) return null;
  return (
    <div className="fixed inset-0 z-40 flex items-end sm:items-center justify-center bg-ink/50 p-0 sm:p-6" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div ref={ref} role="dialog" aria-modal aria-label={title}
        className={`max-h-[92vh] w-full overflow-y-auto rounded-t-xl sm:rounded-xl bg-paper-raised shadow-2xl ${wide ? 'sm:max-w-3xl' : 'sm:max-w-lg'}`}>
        <div className="flex items-center justify-between border-b border-line px-5 py-3.5">
          <h2 className="text-lg font-bold">{title}</h2>
          <button type="button" onClick={onClose} className="rounded p-1 text-ink-soft hover:bg-paper-sunk" aria-label="Close">✕</button>
        </div>
        <div className="px-5 py-4">{children}</div>
        {footer && <div className="flex justify-end gap-2 border-t border-line px-5 py-3">{footer}</div>}
      </div>
    </div>
  );
}

export function Empty({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
  return (
    <div className="rounded-lg border border-dashed border-line px-6 py-12 text-center">
      <p className="font-display text-xl font-bold">{title}</p>
      {children && <div className="mx-auto mt-1 max-w-md text-ink-soft">{children}</div>}
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

export function ErrorNote({ message }: { message: string | null }) {
  if (!message) return null;
  return <p role="alert" className="rounded-md bg-danger-tint px-3 py-2 text-[14px] text-danger">{message}</p>;
}

// ---------------------------------------------------------------- toasts
type Toast = { id: number; text: string; tone: 'ok' | 'error' };
const ToastCtx = createContext<(text: string, tone?: 'ok' | 'error') => void>(() => {});
export const useToast = () => useContext(ToastCtx);

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([]);
  const push = useCallback((text: string, tone: 'ok' | 'error' = 'ok') => {
    const id = Date.now() + Math.random();
    setToasts((t) => [...t, { id, text, tone }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4200);
  }, []);
  return (
    <ToastCtx.Provider value={push}>
      {children}
      <div className="pointer-events-none fixed bottom-4 left-1/2 z-50 flex w-full max-w-sm -translate-x-1/2 flex-col gap-2 px-4" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`rounded-md px-4 py-2.5 text-[14px] font-medium shadow-lg ${t.tone === 'ok' ? 'bg-ink text-white' : 'bg-danger text-white'}`}>{t.text}</div>
        ))}
      </div>
    </ToastCtx.Provider>
  );
}

export function copyText(text: string) {
  return navigator.clipboard?.writeText(text).catch(() => undefined);
}
