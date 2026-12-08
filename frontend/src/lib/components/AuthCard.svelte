<script lang="ts">
	let { title, children } = $props();
</script>

<div class="wrap">
	<div class="card panel">
		<div class="brand"><img src="/favicon.svg" alt="" width="28" height="28" /> MomentumDesk</div>
		<h2>{title}</h2>
		{@render children()}
	</div>
</div>

<style>
	.wrap {
		min-height: 100vh;
		display: grid;
		place-items: center;
		padding: 16px;
	}
	.card {
		width: min(380px, 100%);
		padding: 24px;
		display: grid;
		gap: 12px;
	}
	.brand {
		display: flex;
		align-items: center;
		gap: 10px;
		font-size: 18px;
		font-weight: 700;
		margin-bottom: 8px;
	}
</style>
