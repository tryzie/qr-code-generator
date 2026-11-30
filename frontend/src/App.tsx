import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AuthProvider } from './hooks/useAuth';
import { ToastProvider } from './components/ui';
import Layout from './components/Layout';
import LoginPage from './pages/LoginPage';
import SsoPage from './pages/SsoPage';
import EventsPage from './pages/EventsPage';
import EventDetailPage from './pages/EventDetailPage';
import StoragePage from './pages/StoragePage';
import AccountPage from './pages/AccountPage';
import HostsPage from './pages/admin/HostsPage';
import PlansPage from './pages/admin/PlansPage';
import IntegrationsPage from './pages/admin/IntegrationsPage';
import GuestEventPage from './pages/guest/GuestEventPage';
import SlideshowPage from './pages/show/SlideshowPage';

export default function App() {
  return (
    <BrowserRouter basename="/portal">
      <ToastProvider>
        <Routes>
          {/* Guest page opened by the QR code - no login */}
          <Route path="/u/:token" element={<GuestEventPage />} />
          {/* Venue screen - its own link, no login */}
          <Route path="/show/:token" element={<SlideshowPage />} />
          <Route path="/*" element={
            <AuthProvider>
              <Routes>
                <Route path="/login" element={<LoginPage />} />
                <Route path="/sso" element={<SsoPage />} />
                <Route element={<Layout />}>
                  <Route path="/" element={<Navigate to="/events" replace />} />
                  <Route path="/events" element={<EventsPage />} />
                  <Route path="/events/:id/*" element={<EventDetailPage />} />
                  <Route path="/storage" element={<StoragePage />} />
                  <Route path="/account" element={<AccountPage />} />
                  <Route path="/admin/hosts" element={<HostsPage />} />
                  <Route path="/admin/plans" element={<PlansPage />} />
                  <Route path="/admin/integrations" element={<IntegrationsPage />} />
                  <Route path="*" element={<Navigate to="/events" replace />} />
                </Route>
              </Routes>
            </AuthProvider>
          } />
        </Routes>
      </ToastProvider>
    </BrowserRouter>
  );
}
