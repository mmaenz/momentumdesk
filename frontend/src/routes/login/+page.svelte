<script lang="ts">
	import { goto } from '$app/navigation';
	import { api, errorText } from '$lib/api';
	import { setSession } from '$lib/auth.svelte';
	import AuthCard from '$lib/components/AuthCard.svelte';
	import { page } from '$app/state';

	const locked = page.url.searchParams.has('locked');
	import type { User } from '$lib/types';

	let login = $state('');
	let password = $state('');
	let error = $state('');
	let busy = $state(false);

	async function submit(e: SubmitEvent) {
		e.preventDefault();
		busy = true;
		error = '';
		try {
			const r = await api.post<{ token: string; user: User }>('/api/auth/login', { login, password });
			setSession(r.token, r.user);
			goto(r.user.mustChangePassword ? '/change-password' : '/');
		} catch (err) {
			error = errorText(err);
		} finally {
			busy = false;
		}
	}
</script>

<AuthCard title="Sign in">
	{#if locked}
		<p class="notice">Signed out to protect your broker keys (window closed for a while, signed out elsewhere or server
			restarted). Sign in again to unlock them.</p>
	{/if}
	<form onsubmit={submit} class="form">
		<label>Login name or email <input bind:value={login} required autocomplete="username" autocapitalize="none" /></label>
		<label>Password <input type="password" bind:value={password} required autocomplete="current-password" /></label>
		{#if error}<div class="error">{error}</div>{/if}
		<button class="primary" disabled={busy}>
			{#if busy}<span class="spin" aria-hidden="true"></span> Signing in…{:else}Sign in{/if}
		</button>
		{#if busy}<p class="muted step">Checking your password and unlocking your broker keys…</p>{/if}
	</form>
	<p class="muted">No account? Ask the administrator of this instance.</p>
</AuthCard>

<style>
	.form {
		display: grid;
		gap: 12px;
	}
	.spin {
		display: inline-block;
		width: 11px;
		height: 11px;
		margin-right: 6px;
		vertical-align: -1px;
		border: 2px solid rgba(255, 255, 255, 0.35);
		border-top-color: #fff;
		border-radius: 50%;
		animation: spin 0.8s linear infinite;
	}
	@keyframes spin {
		to {
			transform: rotate(360deg);
		}
	}
	.step {
		margin: 0;
		font-size: 12px;
	}
</style>
