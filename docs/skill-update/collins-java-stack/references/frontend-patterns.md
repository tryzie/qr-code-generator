# Frontend Patterns — React + TypeScript + Vite

## Stack

- **React 18** + **TypeScript** (strict mode)
- **Vite** for dev server and bundling
- **Tailwind CSS** for styling (utility-first)
- No `<form>` elements — use controlled state + `onClick` handlers

---

## Project Structure

```
src/
├── components/          # Reusable UI components (PascalCase.tsx)
├── pages/               # Route-level page components
├── services/            # API call functions (<entity>Service.ts)
├── hooks/               # Custom hooks (use<Name>.ts)
├── types/               # TypeScript interfaces and enums
├── constants/           # App-wide constants
└── utils/               # Helper functions
```

---

## API Service Pattern

```typescript
// services/memberService.ts
const BASE_URL = import.meta.env.VITE_API_BASE_URL;

export interface Member {
  id: number;
  nationalId: string;
  phoneNo: string;
  email: string;
  status: MembershipStatus;
  dateCreated: string;
}

export enum MembershipStatus {
  ACTIVE = 'ACTIVE',
  INACTIVE = 'INACTIVE',
  SUSPENDED = 'SUSPENDED',
}

export const getMembers = async (): Promise<Member[]> => {
  const res = await fetch(`${BASE_URL}/api/rest/members`, {
    headers: { Authorization: `Bearer ${localStorage.getItem('token')}` },
  });
  if (!res.ok) throw new Error('Failed to fetch members');
  return res.json();
};

export const createMember = async (data: Partial<Member>): Promise<Member> => {
  const res = await fetch(`${BASE_URL}/api/rest/members`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${localStorage.getItem('token')}`,
    },
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error('Failed to create member');
  return res.json();
};
```

---

## Page Component Pattern

```tsx
// pages/MembersPage.tsx
import { useEffect, useState } from 'react';
import { getMembers, Member } from '../services/memberService';

const MembersPage = () => {
  const [members, setMembers] = useState<Member[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setMembers([]);          // clear stale data on mount / page switch
    setLoading(true);
    getMembers()
      .then(setMembers)
      .catch(err => setError(err.message))
      .finally(() => setLoading(false));
  }, []);                    // re-fetch when component mounts fresh

  if (loading) return <div>Loading...</div>;
  if (error)   return <div>Error: {error}</div>;

  return (
    <div>
      {members.map(m => <div key={m.id}>{m.nationalId}</div>)}
    </div>
  );
};

export default MembersPage;
```

> **Important**: Always clear state before re-fetching to prevent stale data showing on page switch.

---

## Form / Action Pattern (no `<form>`)

```tsx
const [name, setName] = useState('');
const [submitting, setSubmitting] = useState(false);

const handleSubmit = async () => {
  if (!name.trim()) return;
  setSubmitting(true);
  try {
    await createSomething({ name });
    // success feedback
  } catch (err) {
    // error feedback
  } finally {
    setSubmitting(false);
  }
};

return (
  <div>
    <input value={name} onChange={e => setName(e.target.value)} />
    <button onClick={handleSubmit} disabled={submitting}>
      {submitting ? 'Saving...' : 'Save'}
    </button>
  </div>
);
```

---

## Enum Mirroring from Backend

Mirror backend enums in `types/enums.ts`:

```typescript
export enum ListingStatus {
  PENDING   = 'PENDING',
  ACTIVE    = 'ACTIVE',
  INACTIVE  = 'INACTIVE',
  REJECTED  = 'REJECTED',
}

export enum Role {
  ADMIN  = 'ADMIN',
  MEMBER = 'MEMBER',
  AGENT  = 'AGENT',
}
```

New listings always default to `PENDING`; admin must approve.

---

## Environment Variables (Vite)

In `.env.local`:
```
VITE_API_BASE_URL=http://localhost:9010
```

Access in code: `import.meta.env.VITE_API_BASE_URL`
