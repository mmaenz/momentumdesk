<script lang="ts">
	let { error = false, onretry }: { error?: boolean; onretry: () => void } = $props();
</script>

<div class="wrap">
	<div class="card panel">
		<div class="lock" aria-hidden="true">
			<svg viewBox="0 0 24 24" width="44" height="44" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
				<rect x="4" y="10.5" width="16" height="10" rx="2.2" />
				<path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
				<circle cx="12" cy="15.5" r="1.4" fill="currentColor" stroke="none" />
			</svg>
		</div>
		<h1>Access denied</h1>
		{#if error}
			<p>The MomentumDesk server is not reachable right now.</p>
		{:else}
			<p>This MomentumDesk instance has not been set up yet, so nobody can sign in.</p>
			<p class="muted">
				The administrator creates the first account on the server with
				<code>./setup.sh</code> (macOS / Linux) or <code>setup.cmd</code> (Windows).
			</p>
		{/if}
		<button onclick={onretry}>Check again</button>
	</div>
</div>

<style>
	.wrap {
		min-height: 100vh;
		display: grid;
		place-items: center;
		padding: 16px;
		background: radial-gradient(ellipse at 50% 30%, color-mix(in srgb, var(--down) 12%, transparent), transparent 60%);
	}
	.card {
		width: min(440px, 100%);
		padding: 32px 28px;
		display: grid;
		gap: 12px;
		justify-items: center;
		text-align: center;
	}
	.lock {
		display: grid;
		place-items: center;
		width: 84px;
		height: 84px;
		border-radius: 50%;
		color: var(--down);
		background: color-mix(in srgb, var(--down) 14%, transparent);
		border: 1px solid color-mix(in srgb, var(--down) 40%, transparent);
		margin-bottom: 4px;
	}
	h1 {
		margin: 0;
		font-size: 26px;
		letter-spacing: 0.02em;
	}
	p {
		margin: 0;
		line-height: 1.5;
	}
	button {
		margin-top: 8px;
	}
</style>
