<script lang="ts">
	import '../app.css';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { auth, logout, updateUser } from '$lib/auth.svelte';
	import { connectStream, disconnectStream, streamState, subscribe } from '$lib/stream.svelte';
	import { loadSession, session } from '$lib/session.svelte';
	import { api } from '$lib/api';
	import { beep } from '$lib/indicators';
	import type { SystemStatus } from '$lib/types';
	import { instance, loadInstance } from '$lib/instance.svelte';
	import { startRatings, stopRatings } from '$lib/ratings.svelte';
	import { fx, loadFx, stopFx } from '$lib/fx.svelte';
	import { price as fmtPrice } from '$lib/format';
	import AccessDenied from '$lib/components/AccessDenied.svelte';
	import BootProgress, { type Step } from '$lib/components/BootProgress.svelte';
	import { onMount, untrack } from 'svelte';

	let { children } = $props();

	const PUBLIC = ['/login'];
	/** pages only administrators may open; anyone else is sent to the dashboard without seeing them */
	const ADMIN_ONLY = ['/settings'];
	let status = $state<SystemStatus | null>(null);
	let toasts = $state<{ id: number; text: string }[]>([]);
	let ready = $state(false);
	/** startup screen after sign-in (or a reload) until the page can be shown */
	let steps = $state<Step[]>([]);
	const STEP = { stream: 0, profile: 1, brokers: 2, fx: 3 } as const;

	function begin(i: number) {
		steps[i].state = 'run';
		const t0 = performance.now();
		return (ok: boolean, note?: string) => {
			steps[i].state = ok ? 'ok' : 'fail';
			steps[i].ms = performance.now() - t0;
			if (note) steps[i].note = note;
		};
	}

	function tracked<T>(i: number, p: Promise<T>): Promise<T> {
		const done = begin(i);
		return p.then(
			(v) => (done(true), v),
			(e) => {
				done(false, e?.message);
				throw e;
			}
		);
	}

	// the live connection is not waited for (it reconnects on its own): its step is shown while it lasts
	let streamStep: ((ok: boolean) => void) | null = null;
	$effect(() => {
		if (streamState.connected && streamStep) {
			streamStep(true);
			streamStep = null;
		}
	});

	const isPublic = $derived(PUBLIC.includes(page.url.pathname));
	const isAdmin = $derived(auth.user?.role === 'ADMIN');
	const forbidden = $derived(ADMIN_ONLY.some((p) => page.url.pathname === p || page.url.pathname.startsWith(p + '/')) && !isAdmin);
	$effect(() => {
		if (forbidden && auth.token) goto('/', { replaceState: true });
	});
	// nobody can sign in before the setup script has created the first administrator
	const denied = $derived(instance.loaded && (!instance.initialized || instance.error));

	onMount(loadInstance);

	$effect(() => {
		if (instance.loaded && !instance.initialized && !instance.error && auth.token) logout(); // instance was reset
	});

	$effect(() => {
		if (instance.loaded && !denied && !auth.token && !isPublic) goto('/login');
	});

	// accounts added or reset by the administrator: nothing else works until the password is changed
	const mustChange = $derived(!!auth.token && !!auth.user?.mustChangePassword);
	$effect(() => {
		if (mustChange && page.url.pathname !== '/change-password') goto('/change-password');
	});

	$effect(() => {
		const token = auth.token;
		if (!token || denied || mustChange) {
			disconnectStream();
			ready = false;
			return;
		}
		// Depend only on token/denied: subscribe() and the stream read reactive state (connected), and tracking that
		// would tear everything down and reload it on every (re)connect.
		let live = true;
		const { off, timer } = untrack(() => {
			steps = [
				{ label: 'Connecting live updates', state: 'wait' },
				{ label: 'Loading profile and settings', state: 'wait' },
				{ label: 'Loading broker connections', state: 'wait' },
				{ label: 'Loading exchange rate (ECB)', state: 'wait' }
			];
			streamStep = streamState.connected ? (begin(STEP.stream)(true), null) : begin(STEP.stream);
			connectStream(token);
			startRatings();
			loadSession((step, p) => tracked(STEP[step], p))
				.then(() => {
					if (!live) return;
					const done = begin(STEP.fx);
					// loadFx never fails: it falls back to USD and sets fx.error
					return loadFx(session.settings?.currency).then(() => done(!fx.error, fx.error ? 'shown in USD' : undefined));
				})
				.then(() => live && (ready = true))
				.catch(() => live && (ready = true));
			const off = subscribe('/user/queue/alerts', (a) => {
				toast(`🔔 ${a.symbol} ${a.direction === 'ABOVE' ? '≥' : '≤'} ${fmtPrice(a.target)} (last ${fmtPrice(a.price)}) ${fx.currency}`);
				if (session.settings?.soundAlerts) beep(1046, 250);
			});
			const poll = () => api.get<SystemStatus>('/api/system/status').then((s) => (status = s)).catch(() => {});
			poll();
			return { off, timer: setInterval(poll, 15000) };
		});
		return () => {
			live = false;
			off();
			stopRatings();
			stopFx();
			clearInterval(timer);
		};
	});

	function toast(text: string) {
		const id = Date.now() + Math.random();
		toasts = [...toasts, { id, text }];
		setTimeout(() => (toasts = toasts.filter((t) => t.id !== id)), 8000);
	}

	async function ackKeysNotice() {
		await api.post('/api/profile/credentials-notice/ack').catch(() => {});
		if (auth.user) updateUser({ ...auth.user, credentialsNotice: false });
	}

	function signOut() {
		menuOpen = false;
		logout();
		goto('/login');
	}

	// user menu (click on the name): Profile, Settings (admins), Sign out
	let menuOpen = $state(false);
	let menuEl = $state<HTMLElement | null>(null);
	$effect(() => {
		page.url.pathname; // close after navigating
		menuOpen = false;
	});
	$effect(() => {
		if (!menuOpen) return;
		const outside = (e: PointerEvent) => {
			if (menuEl && !menuEl.contains(e.target as Node)) menuOpen = false;
		};
		const key = (e: KeyboardEvent) => {
			if (e.key === 'Escape') menuOpen = false;
		};
		document.addEventListener('pointerdown', outside);
		document.addEventListener('keydown', key);
		return () => {
			document.removeEventListener('pointerdown', outside);
			document.removeEventListener('keydown', key);
		};
	});

	const links = [
		{ href: '/', label: 'Dashboard' },
		{ href: '/trading', label: 'Trading' },
		{ href: '/journal', label: 'Journal' },
		{ href: '/news', label: 'News' }
	];

	const sessionLabel: Record<string, string> = {
		PRE_MARKET: 'Pre-market',
		REGULAR: 'Market open',
		AFTER_HOURS: 'After hours',
		CLOSED: 'Closed'
	};
</script>

{#if !instance.loaded}
	<BootProgress title="Starting MomentumDesk" steps={[{ label: 'Contacting the server', state: 'run' }]} />
{:else if denied}
	<AccessDenied error={instance.error} onretry={loadInstance} />
{:else if isPublic || (mustChange && page.url.pathname === '/change-password')}
	{@render children()}
{:else if mustChange}
	<!-- redirecting to the password change -->
{:else if auth.token}
	<header>
		<a class="brand" href="/">
			<img src="/favicon.svg" alt="" width="20" height="20" />
			MomentumDesk
		</a>
		<nav>
			{#each links as l}
				<a href={l.href} class:active={page.url.pathname === l.href}>{l.label}</a>
			{/each}
		</nav>
		<div class="status">
			{#if status}
				<span class="badge" title="US market session (New York time)">{sessionLabel[status.session] ?? status.session}</span>
				<span
					class="dot"
					class:on={status.streamStatus === 'streaming'}
					title={`Realtime: ${status.streamStatus} · ${status.streamSymbols.length} symbols`}
				></span>
			{/if}
			<a
				href="/profile#currency"
				class="badge fx"
				class:warn={!!fx.error}
				title={fx.error ||
					(fx.currency === 'EUR'
						? `Amounts and prices in euro. Live values at the ECB reference rate of ${fx.rateDate}: 1 € = ${fx.usdPerEur.toFixed(4)} $. Orders are sent to the broker in USD.`
						: 'Amounts and prices in US dollars, as traded.')}
			>{fx.currency === 'EUR' ? '€ EUR' : '$ USD'}</a>
			<span class="dot" class:on={streamState.connected} title="Browser live connection"></span>
			<div class="usermenu" bind:this={menuEl}>
				<button
					class="ghost small user"
					class:active={menuOpen || page.url.pathname === '/profile' || page.url.pathname === '/settings'}
					aria-haspopup="menu"
					aria-expanded={menuOpen}
					onclick={() => (menuOpen = !menuOpen)}
				>
					<span class="name">{auth.user?.displayName}</span>
					<span class="caret" aria-hidden="true">▾</span>
				</button>
				{#if menuOpen}
					<div class="menu" role="menu">
						<div class="who muted">{auth.user?.username}{#if isAdmin} · admin{/if}</div>
						<a href="/profile" role="menuitem" class:current={page.url.pathname === '/profile'}>Profile</a>
						{#if isAdmin}
							<a href="/settings" role="menuitem" class:current={page.url.pathname === '/settings'}>Settings</a>
						{/if}
						<hr />
						<button role="menuitem" onclick={signOut}>Sign out</button>
					</div>
				{/if}
			</div>
		</div>
	</header>
	{#if auth.user?.credentialsNotice}
		<div class="notice banner keys-lost" role="alert">
			<strong>Your broker API keys were deleted.</strong> An administrator reset your password. Broker keys are encrypted
			with your own password, so nobody (not even the administrator) can recover them after a reset. Please enter your
			Alpaca keys again under <a href="/profile#brokers">Profile → Broker connections</a>.
			<button class="small" onclick={ackKeysNotice}>Got it</button>
		</div>
	{/if}
	{#if status && !status.marketDataConfigured}
		<div class="notice banner">
			{#if isAdmin}
				Market data is off. Add free Alpaca keys under <a href="/settings#api-keys">Settings → API keys</a>; the stream
				starts right away.
			{:else}
				Market data is off. Ask an administrator to add the Alpaca market-data keys.
			{/if}
		</div>
	{/if}
	<main>
		{#if ready && !forbidden}
			{@render children()}
		{:else}
			<BootProgress title="Loading your workspace" {steps} />
		{/if}
	</main>
	<div class="toasts">
		{#each toasts as t (t.id)}
			<div class="toast">{t.text}</div>
		{/each}
	</div>
{/if}

<style>
	header {
		display: flex;
		align-items: center;
		gap: 20px;
		padding: 8px 16px;
		border-bottom: 1px solid var(--border);
		background: var(--panel);
		position: sticky;
		top: 0;
		z-index: 10;
		flex-wrap: wrap;
	}
	.brand {
		display: flex;
		align-items: center;
		gap: 8px;
		font-weight: 700;
		color: var(--text);
		font-size: 14px;
	}
	nav {
		display: flex;
		gap: 4px;
		flex: 1;
		flex-wrap: wrap;
	}
	nav a {
		color: var(--muted);
		padding: 4px 10px;
		border-radius: 4px;
	}
	nav a:hover {
		color: var(--text);
	}
	nav a.active {
		color: var(--text);
		background: var(--panel-2);
	}
	.status {
		display: flex;
		align-items: center;
		gap: 10px;
	}
	.dot {
		width: 8px;
		height: 8px;
		border-radius: 50%;
		background: var(--down);
		display: inline-block;
	}
	.dot.on {
		background: var(--up);
	}
	.banner {
		margin: 8px 16px 0;
	}
	.keys-lost {
		border-color: var(--down);
	}
	.keys-lost button {
		margin-left: 8px;
	}
	.toasts {
		position: fixed;
		right: 16px;
		bottom: 16px;
		display: grid;
		gap: 8px;
		z-index: 50;
	}
	.toast {
		background: var(--panel-2);
		border: 1px solid var(--warn);
		padding: 10px 14px;
		border-radius: 6px;
		box-shadow: 0 6px 20px rgba(0, 0, 0, 0.4);
	}
	.usermenu {
		position: relative;
	}
	.user {
		display: flex;
		align-items: center;
		gap: 6px;
		color: var(--muted);
	}
	.user:hover,
	.user.active {
		color: var(--text);
	}
	.caret {
		font-size: 10px;
	}
	.menu {
		position: absolute;
		right: 0;
		top: calc(100% + 6px);
		min-width: 180px;
		background: var(--panel);
		border: 1px solid var(--border);
		border-radius: 6px;
		box-shadow: 0 8px 24px rgba(0, 0, 0, 0.45);
		padding: 4px;
		display: grid;
		z-index: 20;
	}
	.menu .who {
		padding: 6px 10px 4px;
		font-size: 12px;
	}
	.menu a,
	.menu button {
		display: block;
		width: 100%;
		text-align: left;
		padding: 6px 10px;
		border: 0;
		border-radius: 4px;
		background: none;
		color: var(--text);
		font: inherit;
		cursor: pointer;
		text-decoration: none;
	}
	.menu a:hover,
	.menu button:hover,
	.menu a.current {
		background: var(--panel-2);
	}
	.menu hr {
		border: 0;
		border-top: 1px solid var(--border);
		margin: 4px 0;
	}
	@media (max-width: 700px) {
		.user .name {
			max-width: 90px;
			overflow: hidden;
			text-overflow: ellipsis;
			white-space: nowrap;
		}
	}
	.fx {
		text-decoration: none;
		font-variant-numeric: tabular-nums;
	}
	.fx.warn {
		color: var(--warn);
		border-color: var(--warn);
	}
</style>
