<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import type { AiRotation, AiSettings } from '$lib/types';

	let rotation = $state<AiRotation | null>(null);
	let msg = $state<{ ok: boolean; text: string } | null>(null);

	onMount(() => {
		api.get<AiSettings>('/api/ai/settings')
			.then((s) => (rotation = s.rotation))
			.catch((e) => (msg = { ok: false, text: errorText(e) }));
	});

	async function save(value: AiRotation) {
		try {
			rotation = (await api.put<AiSettings>('/api/ai/rotation', { rotation: value })).rotation;
			msg = { ok: true, text: 'Saved.' };
		} catch (err) {
			msg = { ok: false, text: errorText(err) };
		}
	}
</script>

<section class="panel" id="ai-rotation">
	<h2>AI news rating</h2>
	<p class="muted">
		Ratings are always shared: each news item is rated once and everyone sees the rating. Every user's rating run may use
		their own AI services and every service another user shares. Each rating counts against the service's own limits and
		its owner's daily limit; the owner's key pays.
	</p>
	{#if rotation}
		<div class="choices">
			<label class="check choice">
				<input type="radio" name="rotation" checked={rotation === 'ROUND_ROBIN'} onchange={() => save('ROUND_ROBIN')} />
				<span>
					Fair rotation
					<small class="muted">
						Items are spread over all usable services, the next one with every item, weighted by how much of each one's
						quota is left, so all of them (and all users who share) are used evenly.
					</small>
				</span>
			</label>
			<label class="check choice">
				<input type="radio" name="rotation" checked={rotation === 'FAILOVER'} onchange={() => save('FAILOVER')} />
				<span>
					Failover
					<small class="muted">
						A user's run takes their own services first, in their order; the services others share only take over when
						those fail, are paused or reach a limit.
					</small>
				</span>
			</label>
		</div>
	{/if}
	{#if msg}<div class={msg.ok ? 'ok' : 'error'}>{msg.text}</div>{/if}
</section>

<style>
	.choices {
		display: grid;
		gap: 10px;
		margin-bottom: 6px;
	}
	.choice {
		align-items: flex-start;
	}
	.choice input {
		margin-top: 3px;
	}
	.choice small {
		display: block;
		margin-top: 2px;
	}
</style>
