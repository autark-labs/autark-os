import { revealSetupDetails, SetupPanel } from './OnboardingPage/SetupPanel';
import { useState } from 'react';
import { ArrowRight, Loader2 } from 'lucide-react';
import { AdminSecurityAPIClient, type AdminSecurityStatus } from '@/api/AdminSecurityAPIClient';
import { apiErrorMessage } from '@/api/httpClient';
import { markAdminSessionActive } from '@/lib/adminSecuritySession';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { Input } from '@/components/ui/input';

type AdminSecurityGateProps = {
  status: AdminSecurityStatus;
  onAuthenticated: () => void;
  sessionEndedReason?: 'expired' | 'logout' | null;
};

function AdminSecurityGate({ status, onAuthenticated, sessionEndedReason = null }: AdminSecurityGateProps) {
  const [password, setPassword] = useState('');
  const [setupCode, setSetupCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const submitDisabled = busy || password.length < 12 || (!status.claimed && !setupCode.trim());
  const submitDisabledReason = busy
    ? 'Autark-OS is already checking this admin login.'
    : password.length < 12
      ? 'Enter an admin password with at least 12 characters.'
      : 'Confirm the setup code before claiming Autark-OS.';

  async function submit() {
    setBusy(true);
    setError('');
    try {
      const session = status.claimed
        ? await AdminSecurityAPIClient.login(password)
        : await AdminSecurityAPIClient.claim(setupCode, password);
      if (!session.authorized) {
        setError(session.message || 'Autark-OS could not verify this admin login.');
        return;
      }
      markAdminSessionActive(true);
      onAuthenticated();
    } catch (submitError) {
      setError(apiErrorMessage(submitError, 'Autark-OS could not verify this admin login.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <SetupPanel
      step={status.claimed ? undefined : 'Owner'}
      title={status.claimed ? 'Welcome back' : 'Protect your server'}
      actions={
        <DisabledAction className="w-full" disabled={submitDisabled} reason={submitDisabledReason}>
          <ProjectPrimaryButton className="project-primary h-10 w-full" disabled={submitDisabled} form="admin-login" type="submit">
            {status.claimed ? 'Sign in' : 'Claim and continue'}
            {busy ? <Loader2 className="size-4 animate-spin" /> : <ArrowRight className="size-4" />}
          </ProjectPrimaryButton>
        </DisabledAction>
      }
    >
      <p className="text-slate-600">
        {status.claimed ? 'Sign in to manage this server.' : 'Use the one-time code shown by the installer, then choose an admin password.'}
      </p>
      {sessionEndedReason && (
        <p className="rounded-xl bg-sky-100 p-3 text-sky-950" role="status">
          {sessionEndedReason === 'logout'
            ? 'You are logged out. Log in again when you are ready.'
            : 'Your administrator session ended. Log in again to continue.'}
        </p>
      )}
      <form className="grid gap-4" id="admin-login" onSubmit={event => {
        event.preventDefault();
        if (!submitDisabled) void submit();
      }}>
        {!status.claimed && (
          <label className="grid gap-2 font-semibold">
            Confirm setup code
            <Input autoComplete="one-time-code" className="h-11 font-normal" onChange={event => setSetupCode(event.target.value)} value={setupCode} />
          </label>
        )}
        <div className="grid gap-1.5">
          <label className="grid gap-2 font-semibold">
            Admin password
            <Input aria-describedby={status.claimed ? undefined : 'password-tip'} autoComplete={status.claimed ? 'current-password' : 'new-password'}
              className="h-11 font-normal" minLength={12} onChange={event => setPassword(event.target.value)} type="password" value={password} />
          </label>
          {!status.claimed && <p id="password-tip" className="text-xs text-slate-600">Choose at least 12 characters.</p>}
        </div>
        {error && <p role="alert" className="rounded-xl bg-red-50 p-3 text-red-800">{error}</p>}
      </form>
      <details onToggle={revealSetupDetails} className="py-1">
        <summary className="cursor-pointer font-semibold">{status.claimed ? 'Forgot your password?' : 'Can’t find the code?'}</summary>
        <p className="mt-3 text-slate-600">
          {status.claimed ? 'Run this on the server to reset the password. Your apps, settings and backups stay in place.'
            : 'Run this on the server to see your one-time code.'}
        </p>
        <code className="mt-2 block rounded-lg bg-slate-200 p-3 text-xs">{status.claimed ? status.passwordResetCommand : status.setupCodeCommand}</code>
      </details>
    </SetupPanel>
  );
}

export default AdminSecurityGate;
