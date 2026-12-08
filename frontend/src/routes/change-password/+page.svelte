<script lang="ts">
	import { goto } from '$app/navigation';
	import { api, errorText } from '$lib/api';
	import { auth, logout, setSession } from '$lib/auth.svelte';
	import AuthCard from '$lib/components/AuthCard.svelte';
	import type { User } from '$lib/types';

	let current = $state('');
	let next = $state('');
	let repeat = $state('');
	let error = $state('');
	let busy = $state(false);

	const problems = $derived.by(() => {
		const p: string[] = [];
		if (next.length < 12) p.push('at least 12 characters');
		if (!/[A-Z]/.test(next) || !/[a-z]/.test(next) || !/[0-9]/.test(next)) p.push('upper- and lowercase letters and digits');
		if (next && next === current) p.push('different from the initial password');
		return p;
	});

	async function submit(e: SubmitEvent) {
		e.preventDefault();
		error = '';
		if (problems.length) return;
		if (next !== repeat) {
			error = 'The new passwords do not match';
			return;
		}
		busy = true;
		try {
			const r = await api.post<{ token: string; user: User }>('/api/profile/password', { currentPassword: current, newPassword: next });
			setSession(r.token, r.user);
			goto('/');
		} catch (err) {
			error = errorText(err);
		} finally {
			busy = false;
		}
	}

	function cancel() {
		logout();
		goto('/login');
	}
</script>

<AuthCard title="Choose your password">
	<p class="muted">
		Welcome{auth.user?.displayName ? `, ${auth.user.displayName}` : ''}. Your account was set up (or its password reset) by the
		administrator. Please replace the initial password with your own before you continue.
	</p>
	{#if auth.user?.credentialsNotice}
		<p class="keys-lost" role="alert">
			<strong>Your broker API keys were deleted with the reset.</strong> They are encrypted with your password, so they
			cannot be recovered. After saving, enter your Alpaca keys again under Profile → Broker connections.
		</p>
	{/if}
	<form onsubmit={submit} class="form">
		<label>Initial password <input type="password" bind:value={current} required autocomplete="current-password" /></label>
		<label>New password <input type="password" bind:value={next} required minlength="12" maxlength="128" autocomplete="new-password" /></label>
		<label>Repeat new password <input type="password" bind:value={repeat} required autocomplete="new-password" /></label>
		{#if next && problems.length}<div class="muted small">Needs: {problems.join(', ')}</div>{/if}
		{#if error}<div class="error">{error}</div>{/if}
		<button class="primary" disabled={busy || problems.length > 0}>{busy ? 'Saving…' : 'Save and continue'}</button>
		<button type="button" class="ghost" onclick={cancel}>Sign out</button>
	</form>
</AuthCard>

<style>
	.form {
		display: flex;
		flex-direction: column;
		gap: 10px;
	}
	.small {
		font-size: 12px;
	}
	.keys-lost {
		border: 1px solid var(--down);
		border-radius: 6px;
		padding: 8px 10px;
	}
</style>
