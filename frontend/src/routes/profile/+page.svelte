<script lang="ts">
	import SecretInput from '$lib/components/SecretInput.svelte';
	import AiSettingsPanel from '$lib/components/AiSettingsPanel.svelte';
	import RecorderSettingsPanel from '$lib/components/RecorderSettingsPanel.svelte';
	import { fx, loadFx, SYMBOL } from '$lib/fx.svelte';
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { auth, setSession, updateUser } from '$lib/auth.svelte';
	import { loadSession, session } from '$lib/session.svelte';
	import { money } from '$lib/format';
	import type { AccountInfo, ApiKeyView, BrokerAccount, BrokerType, Settings, User } from '$lib/types';

	type Msg = { ok: boolean; text: string } | null;

	let displayName = $state(auth.user?.displayName ?? '');
	let timezone = $state(auth.user?.timezone ?? 'America/New_York');
	let profileMsg = $state<Msg>(null);

	let currentPassword = $state('');
	let newPassword = $state('');
	let pwMsg = $state<Msg>(null);

	let s = $state<Settings>({ ...(session.settings as Settings) });
	let settingsMsg = $state<Msg>(null);

	let brokerForm = $state<{ id?: number; type: BrokerType; label: string; paper: boolean; apiKey: string; apiSecret: string; ibkrAccountId: string; gatewayUrl: string } | null>(null);
	let brokerMsg = $state<Msg>(null);
	let tests = $state<Record<number, string>>({});

	const zones = (() => {
		try {
			return (Intl as any).supportedValuesOf('timeZone') as string[];
		} catch {
			return ['America/New_York', 'Europe/Berlin', 'UTC'];
		}
	})();

	const cs = $derived(SYMBOL[s?.currency ?? 'EUR'] ?? '€');
	const isAdmin = $derived(auth.user?.role === 'ADMIN');
	let apiKeys = $state<ApiKeyView[]>([]);
	let keyEdits = $state<Record<string, string>>({});
	let keysMsg = $state<Msg>(null);

	onMount(() => {
		loadSession().then(() => (s = { ...(session.settings as Settings) }));
		if (auth.user?.role === 'ADMIN') loadKeys();
	});

	async function loadKeys() {
		try {
			apiKeys = await api.get<ApiKeyView[]>('/api/admin/api-keys');
			keyEdits = {};
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	}

	async function saveKeys(e: SubmitEvent) {
		e.preventDefault();
		const body = Object.fromEntries(Object.entries(keyEdits).filter(([, v]) => v.trim() !== ''));
		if (Object.keys(body).length === 0) {
			keysMsg = { ok: false, text: 'Nothing to save: type a new value first' };
			return;
		}
		try {
			apiKeys = await api.put<ApiKeyView[]>('/api/admin/api-keys', body);
			keyEdits = {};
			keysMsg = { ok: true, text: 'API keys saved; services reconnect automatically' };
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	}

	async function clearKey(k: ApiKeyView) {
		if (!confirm(`Remove the stored ${k.label}?`)) return;
		try {
			apiKeys = await api.put<ApiKeyView[]>('/api/admin/api-keys', { [k.name]: '' });
			keysMsg = { ok: true, text: 'Removed' };
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	}

	async function saveProfile(e: SubmitEvent) {
		e.preventDefault();
		try {
			const u = await api.put<User>('/api/profile', { displayName, timezone });
			updateUser(u);
			profileMsg = { ok: true, text: 'Saved' };
		} catch (err) {
			profileMsg = { ok: false, text: errorText(err) };
		}
	}

	async function changePassword(e: SubmitEvent) {
		e.preventDefault();
		try {
			// all other sessions end; this one continues with a fresh token
			const r = await api.post<{ token: string; user: User }>('/api/profile/password', { currentPassword, newPassword });
			setSession(r.token, r.user);
			currentPassword = newPassword = '';
			pwMsg = { ok: true, text: 'Password changed. Other devices are signed out.' };
		} catch (err) {
			pwMsg = { ok: false, text: errorText(err) };
		}
	}

	async function saveSettings(e: SubmitEvent) {
		e.preventDefault();
		if (s.liveTradingEnabled && !session.settings?.liveTradingEnabled &&
			!confirm('Enable LIVE trading? Orders on non-paper accounts will move real money.')) {
			s.liveTradingEnabled = false;
			return;
		}
		try {
			const currencyChanged = s.currency !== session.settings?.currency;
			session.settings = await api.put<Settings>('/api/profile/settings', s);
			s = { ...session.settings };
			if (currencyChanged) await loadFx(s.currency);
			settingsMsg = { ok: true, text: 'Settings saved' };
		} catch (err) {
			settingsMsg = { ok: false, text: errorText(err) };
		}
	}

	function editBroker(b?: BrokerAccount) {
		brokerMsg = null;
		brokerForm = b
			? { id: b.id, type: b.type, label: b.label, paper: b.paper, apiKey: '', apiSecret: '', ibkrAccountId: b.ibkrAccountId ?? '', gatewayUrl: b.gatewayUrl ?? '' }
			: { type: 'ALPACA', label: 'Alpaca paper', paper: true, apiKey: '', apiSecret: '', ibkrAccountId: '', gatewayUrl: '' };
	}

	async function saveBroker(e: SubmitEvent) {
		e.preventDefault();
		if (!brokerForm) return;
		const { id, ...body } = brokerForm;
		try {
			if (id) await api.put(`/api/brokers/${id}`, body);
			else await api.post('/api/brokers', body);
			brokerForm = null;
			await loadSession();
			brokerMsg = { ok: true, text: 'Broker saved' };
		} catch (err) {
			brokerMsg = { ok: false, text: errorText(err) };
		}
	}

	async function removeBroker(b: BrokerAccount) {
		if (!confirm(`Remove ${b.label}? Stored credentials are deleted.`)) return;
		await api.del(`/api/brokers/${b.id}`);
		await loadSession();
	}

	async function test(b: BrokerAccount) {
		tests[b.id] = 'testing…';
		try {
			const a = await api.get<AccountInfo>(`/api/brokers/${b.id}/account`);
			tests[b.id] = `✓ connected · equity ${money(a.equity)} · ${a.status ?? ''}`;
		} catch (err) {
			tests[b.id] = `✗ ${errorText(err)}`;
		}
	}
</script>

<div class="page">
	<div class="two-col">
		<section class="panel">
			<h2>Profile</h2>
			<form class="stack" onsubmit={saveProfile}>
				<label>Login name <input value={auth.user?.username} disabled /></label>
				<label>Email <input value={auth.user?.email} disabled /></label>
				<label>Display name <input bind:value={displayName} required maxlength="100" /></label>
				<label>Time zone
					<select bind:value={timezone}>{#each zones as z}<option>{z}</option>{/each}</select>
				</label>
				<div class="row"><button class="primary">Save profile</button>
					{#if profileMsg}<span class={profileMsg.ok ? 'ok' : 'error'}>{profileMsg.text}</span>{/if}</div>
			</form>
		</section>
		<section class="panel">
			<h2>Password</h2>
			<form class="stack" onsubmit={changePassword}>
				<label>Current password <input type="password" bind:value={currentPassword} required autocomplete="current-password" /></label>
				<label>New password (min. 12) <input type="password" bind:value={newPassword} required minlength="12" autocomplete="new-password" /></label>
				<div class="row"><button>Change password</button>
					{#if pwMsg}<span class={pwMsg.ok ? 'ok' : 'error'}>{pwMsg.text}</span>{/if}</div>
				<p class="muted note">
					Your broker API keys are encrypted with your password. Changing it here keeps them. If you forget it and an
					administrator resets it, the keys are <strong>deleted</strong> and you must enter them again.
				</p>
			</form>
		</section>
	</div>

	<section class="panel">
		<form onsubmit={saveSettings}>
			<h2>Scanner criteria</h2>
			<p class="muted">Applied to every scanner. Defaults: 2–20 (your currency), up 10%+, 5x relative volume, float under 20M.</p>
			<div class="grid-form">
				<label>Min price ({cs}) <input type="number" step="0.01" min="0" bind:value={s.minPrice} /></label>
				<label>Max price ({cs}) <input type="number" step="0.01" min="0" bind:value={s.maxPrice} /></label>
				<label>Max float (millions) <input type="number" step="0.1" min="0" bind:value={s.maxFloatMillions} /></label>
				<label>Min relative volume (x) <input type="number" step="0.1" min="0" bind:value={s.minRelVolume} /></label>
				<label>Min change today (%) <input type="number" step="0.5" bind:value={s.minChangePct} /></label>
				<label>Min volume (shares) <input type="number" step="10000" min="0" bind:value={s.minVolume} /></label>
				<label class="check"><input type="checkbox" bind:checked={s.requireNews} /> Require news catalyst</label>
				<label class="check"><input type="checkbox" bind:checked={s.soundAlerts} /> Sound alerts</label>
			</div>

			<h2 class="spaced" id="currency">Currency</h2>
			<div class="grid-form">
				<label>Show prices and amounts in
					<select bind:value={s.currency}>
						<option value="EUR">Euro (€)</option>
						<option value="USD">US dollar ($)</option>
					</select>
				</label>
				<p class="muted note">
					US stocks trade in USD: brokers receive orders in USD and the order ticket shows the converted prices before you
					send. Live values use the latest ECB euro reference rate{fx.rateDate ? ` (${fx.rateDate}: 1 € = ${fx.usdPerEur.toFixed(4)} $)` : ''};
					journal and tax figures use the rate of each trade's date. Switching does not convert the values below (price
					range, risk, stop distance): they are read in the selected currency.
				</p>
			</div>

			<h2 class="spaced">Trading</h2>
			<div class="grid-form">
				<label>Risk per trade ({cs}) <input type="number" step="1" min="0" bind:value={s.riskPerTrade} /></label>
				<label>Reward : risk <input type="number" step="0.1" min="0.1" bind:value={s.rewardRiskRatio} /></label>
				<label>Default stop distance ({cs}) <input type="number" step="0.01" min="0.01" bind:value={s.defaultStopCents} /></label>
				<label class="check"><input type="checkbox" bind:checked={s.hotkeysEnabled} /> Order hotkeys (Shift+B/S/F)</label>
				<label class="check live"><input type="checkbox" bind:checked={s.liveTradingEnabled} /> Allow live (real-money) orders</label>
			</div>
			<div class="row spaced"><button class="primary">Save settings</button>
				{#if settingsMsg}<span class={settingsMsg.ok ? 'ok' : 'error'}>{settingsMsg.text}</span>{/if}</div>
		</form>
	</section>

	<AiSettingsPanel />

	{#if isAdmin}
		<section class="panel">
			<h2>API keys <span class="badge">admin</span></h2>
			<p class="muted">
				Market data, news and float lookups for the whole instance. Free keys:
				<a href="https://alpaca.markets" target="_blank" rel="noreferrer">alpaca.markets</a> (market data, required for scanners),
				<a href="https://site.financialmodelingprep.com" target="_blank" rel="noreferrer">FMP</a> (real float),
				<a href="https://finnhub.io" target="_blank" rel="noreferrer">Finnhub</a>. Secrets are stored encrypted; leave a field
				empty to keep its current value.
			</p>
			<form onsubmit={saveKeys}>
				<table>
					<thead><tr><th>Key</th><th>Current</th><th>New value</th><th></th></tr></thead>
					<tbody>
						{#each apiKeys as k (k.name)}
							<tr>
								<td>{k.label}</td>
								<td class="mono">
									{#if k.configured}{k.hint}{#if k.source === 'environment'} <span class="muted">(from .env)</span>{/if}
									{:else}<span class="muted">not set</span>{/if}
								</td>
								<td>
									<input
										type={k.secret ? 'password' : 'text'}
										autocomplete="off"
										placeholder={k.configured ? 'change…' : 'add…'}
										bind:value={keyEdits[k.name]}
									/>
								</td>
								<td class="num">
									{#if k.source === 'settings'}<button type="button" class="small ghost" onclick={() => clearKey(k)} aria-label="Remove">✕</button>{/if}
								</td>
							</tr>
						{/each}
					</tbody>
				</table>
				<div class="row spaced"><button class="primary">Save API keys</button>
					{#if keysMsg}<span class={keysMsg.ok ? 'ok' : 'error'}>{keysMsg.text}</span>{/if}</div>
			</form>
		</section>
	{/if}

	{#if isAdmin}<RecorderSettingsPanel />{/if}

	<section class="panel" id="brokers">
		<div class="panel-head">
			<h2>Broker connections</h2>
			<button class="primary" onclick={() => editBroker()}>+ Add broker</button>
		</div>
		{#if brokerMsg}<div class={brokerMsg.ok ? 'ok' : 'error'}>{brokerMsg.text}</div>{/if}
		<p class="muted note">
			API keys are encrypted with a key that only your password unlocks; the server can use them only while you are
			signed in with a window open. An administrator password reset deletes them. IBKR needs no keys here: you log in
			on your own IBKR gateway (button next to the broker switch on the dashboard).
		</p>
		<table>
			<thead><tr><th>Name</th><th>Broker</th><th>Mode</th><th>Key</th><th>Status</th><th></th></tr></thead>
			<tbody>
				{#each session.brokers as b (b.id)}
					<tr>
						<td>{b.label}</td>
						<td>{b.type}{b.ibkrAccountId ? ` · ${b.ibkrAccountId}` : ''}</td>
						<td><span class="badge" class:paper={b.paper} class:live={!b.paper}>{b.paper ? 'PAPER' : 'LIVE'}</span></td>
						<td class="mono">{b.apiKeyHint ?? '—'}</td>
						<td class="status">{tests[b.id] ?? ''}</td>
						<td class="num">
							<button class="small" onclick={() => test(b)}>Test</button>
							<button class="small" onclick={() => editBroker(b)}>Edit</button>
							<button class="small ghost" onclick={() => removeBroker(b)} aria-label="Remove">✕</button>
						</td>
					</tr>
				{:else}<tr><td colspan="6" class="muted">No brokers yet.</td></tr>{/each}
			</tbody>
		</table>

		{#if brokerForm}
			<form class="broker-form" onsubmit={saveBroker}>
				<div class="grid-form">
					<label>Broker
						<select bind:value={brokerForm.type}><option value="ALPACA">Alpaca</option><option value="IBKR">Interactive Brokers</option></select>
					</label>
					<label>Name <input bind:value={brokerForm.label} required maxlength="100" /></label>
					<label class="check"><input type="checkbox" bind:checked={brokerForm.paper} /> Paper / simulated account</label>
				</div>
				{#if brokerForm.type === 'ALPACA'}
					<p class="muted">
						Create API keys at alpaca.markets (Paper Trading dashboard for paper keys). Keys are encrypted with AES-256-GCM
						before they are stored.{#if brokerForm.id} Leave blank to keep the stored keys.{/if}
					</p>
					<div class="grid-form">
						<label>API key ID <input bind:value={brokerForm.apiKey} autocomplete="off" required={!brokerForm.id} /></label>
						<label>Secret key <SecretInput bind:value={brokerForm.apiSecret} required={!brokerForm.id} /></label>
					</div>
				{:else}
					<p class="muted">
						IBKR runs through your own gateway, started while you are signed in. After saving, use <strong>Log in to IBKR</strong>
						next to the broker switch on the dashboard and sign in with your IBKR user (paper or live, matching the account
						ID); IBKR ends the session daily and whenever your gateway stops.
					</p>
					<div class="grid-form">
						<label>Account ID (e.g. DU1234567) <input bind:value={brokerForm.ibkrAccountId} required /></label>
						<label>Gateway URL (optional) <input bind:value={brokerForm.gatewayUrl} placeholder="https://ibkr-gateway:5000/v1/api" /></label>
					</div>
				{/if}
				{#if !brokerForm.paper}<div class="notice">Live account: orders also need "Allow live orders" in Trading settings.</div>{/if}
				<div class="row"><button class="primary">Save broker</button><button type="button" onclick={() => (brokerForm = null)}>Cancel</button></div>
			</form>
		{/if}
	</section>
</div>

<style>
	.two-col {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
		gap: 12px;
	}
	.stack {
		display: grid;
		gap: 10px;
	}
	.spaced {
		margin-top: 16px;
	}
	.note {
		grid-column: 1 / -1;
		font-size: 12px;
		margin: 0;
	}
	.live {
		color: var(--down);
	}
	.broker-form {
		margin-top: 12px;
		display: grid;
		gap: 10px;
		border-top: 1px solid var(--border);
		padding-top: 12px;
	}
	.status {
		white-space: normal;
		max-width: 360px;
		font-size: 12px;
	}
</style>
