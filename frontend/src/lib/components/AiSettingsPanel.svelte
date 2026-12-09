<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { auth } from '$lib/auth.svelte';
	import { ratings, SCORE_LABEL } from '$lib/ratings.svelte';
	import RatingBadge from './RatingBadge.svelte';
	import SecretInput from './SecretInput.svelte';
	import type { AiConnection, AiModelOption, AiProviderId, AiRotation, AiSettings, Rating } from '$lib/types';

	let current = $state<AiSettings | null>(null);
	let msg = $state<{ ok: boolean; text: string } | null>(null);

	// general settings
	let autoRate = $state(true);
	let scope = $state<'ALL_TAGGED' | 'MY_SYMBOLS'>('ALL_TAGGED');
	let dailyLimit = $state(200);
	let rotation = $state<AiRotation>('ROUND_ROBIN');
	let share = $state(true);

	// add / edit form (editing: null = closed, 0 = new service, else the id)
	let editing = $state<number | null>(null);
	let provider = $state<AiProviderId>('ANTHROPIC');
	let model = $state('');
	let apiKey = $state('');
	let baseUrl = $state('');
	let keyId = $state('');
	let region = $state('us-east-1');
	let ownLimit = $state<number | null>(null);
	let limitPeriod = $state<'DAY' | 'MONTH'>('DAY');
	// cost tracking (Claude, ChatGPT, Grok): admin / management key, monthly budget in USD, xAI team ID
	let adminKey = $state('');
	let dropAdminKey = $state(false);
	let budget = $state<number | null>(null);
	let billingAccount = $state('');
	let checkingCosts = $state<number | null>(null);
	let formMsg = $state('');

	// models offered by the provider for this key (Claude, ChatGPT, Gemini; Brave has a fixed pair)
	const LISTABLE: AiProviderId[] = ['ANTHROPIC', 'OPENAI', 'GEMINI', 'GROK', 'HUGGINGFACE', 'QWEN', 'OPENROUTER', 'BRAVE'];
	let modelOptions = $state<AiModelOption[] | null>(null);
	let modelsFor = $state('');
	let modelsLoading = $state(false);
	let modelsError = $state('');
	let customModel = $state(false);
	const OTHER = '__other__';

	// per-service test results
	let testing = $state<number | null>(null);
	let tests = $state<Record<number, { rating?: Rating; error?: string }>>({});

	const info = $derived(current?.providers.find((p) => p.id === provider));
	const isAdmin = $derived(auth.user?.role === 'ADMIN');
	const editedConn = $derived(current?.connections.find((c) => c.id === editing) ?? null);
	const sameProvider = $derived(editedConn?.provider === provider);

	const KEY_LINKS: Record<string, [string, string]> = {
		ANTHROPIC: ['console.anthropic.com', 'https://console.anthropic.com/settings/keys'],
		OPENAI: ['platform.openai.com', 'https://platform.openai.com/api-keys'],
		GEMINI: ['aistudio.google.com', 'https://aistudio.google.com/apikey'],
		GROK: ['console.x.ai', 'https://console.x.ai'],
		HUGGINGFACE: ['huggingface.co → Access Tokens', 'https://huggingface.co/settings/tokens'],
		QWEN: ['Alibaba Cloud Model Studio', 'https://modelstudio.console.alibabacloud.com/'],
		OPENROUTER: ['openrouter.ai → Keys', 'https://openrouter.ai/settings/keys'],
		BRAVE: ['api-dashboard.search.brave.com', 'https://api-dashboard.search.brave.com'],
		COMPREHEND: ['the AWS IAM console', 'https://console.aws.amazon.com/iam/home#/users']
	};

	/** where the admin key for the cost API is created */
	const ADMIN_LINKS: Record<string, [string, string, string]> = {
		ANTHROPIC: ['Admin key', 'Claude Console → Settings → Admin keys (organization admins)', 'https://console.anthropic.com/settings/admin-keys'],
		OPENAI: ['Admin key', 'OpenAI → Organization settings → Admin keys (organization owners)', 'https://platform.openai.com/settings/organization/admin-keys'],
		GROK: ['Management key', 'xAI Console → Settings → Management keys', 'https://console.x.ai']
	};

	function apply(s: AiSettings) {
		current = s;
		autoRate = s.autoRate;
		scope = s.scope;
		dailyLimit = s.dailyLimit;
		rotation = s.rotation;
		ratings.enabled = s.connections.some((c) => c.enabled);
	}

	onMount(async () => {
		try {
			apply(await api.get<AiSettings>('/api/ai/settings'));
		} catch (e) {
			msg = { ok: false, text: errorText(e) };
		}
	});

	async function run(action: () => Promise<AiSettings>, ok?: string) {
		msg = null;
		try {
			apply(await action());
			if (ok) msg = { ok: true, text: ok };
			return true;
		} catch (err) {
			msg = { ok: false, text: errorText(err) };
			return false;
		}
	}

	function saveGeneral(e: Event) {
		e.preventDefault();
		run(() => api.put<AiSettings>('/api/ai/settings', { autoRate, scope, dailyLimit }), 'Saved.');
	}

	function openForm(c: AiConnection | null) {
		formMsg = '';
		editing = c ? c.id : 0;
		provider = c ? c.provider : (current?.providers.find((p) => p.id !== 'LOCAL')?.id ?? 'ANTHROPIC');
		model = c?.model ?? '';
		apiKey = '';
		baseUrl = c?.baseUrl ?? '';
		keyId = c?.keyId ?? '';
		region = c?.region ?? 'us-east-1';
		ownLimit = c?.dailyLimit ?? null;
		limitPeriod = c?.limitPeriod ?? 'DAY';
		adminKey = '';
		dropAdminKey = false;
		budget = c?.monthlyBudget ?? null;
		billingAccount = c?.billingAccount ?? '';
		share = c ? c.shared : true;
		resetModels();
		if (provider === 'BRAVE' || (c && c.keyConfigured && LISTABLE.includes(c.provider))) loadModels();
	}

	function resetModels() {
		modelOptions = null;
		modelsFor = '';
		modelsError = '';
		customModel = false;
	}

	function changeProvider() {
		model = '';
		resetModels();
		if (provider === 'BRAVE') loadModels();
	}

	async function loadModels() {
		const p = provider;
		modelsLoading = true;
		modelsError = '';
		try {
			const list = await api.post<AiModelOption[]>('/api/ai/models', {
				provider: p,
				apiKey: apiKey.trim() || null,
				connectionId: editing && editedConn?.provider === p ? editing : null
			});
			if (provider !== p) return; // changed meanwhile
			modelOptions = list;
			modelsFor = p;
			// keep a model that is not (or no longer) offered visible, as a typed one
			customModel = !!model && !list.some((m) => m.id === model);
		} catch (err) {
			if (provider === p) modelsError = errorText(err);
		} finally {
			modelsLoading = false;
		}
	}

	function pickModel(e: Event & { currentTarget: HTMLSelectElement }) {
		const v = e.currentTarget.value;
		if (v === OTHER) {
			customModel = true;
		} else {
			customModel = false;
			model = v;
		}
	}

	async function saveConnection(e: Event) {
		e.preventDefault();
		formMsg = '';
		const body = {
			provider,
			model: model.trim() || null,
			apiKey: apiKey.trim() ? apiKey.trim() : null,
			baseUrl: baseUrl.trim() || null,
			keyId: info?.usesAwsCredentials ? keyId.trim().toUpperCase() || null : null,
			region: info?.usesAwsCredentials ? region : null,
			enabled: editedConn ? editedConn.enabled : true,
			dailyLimit: ownLimit ?? 0,
			limitPeriod,
			// null keeps the stored admin key, "" deletes it
			adminKey: !info?.costApi ? null : dropAdminKey ? '' : adminKey.trim() || null,
			monthlyBudget: info?.costApi ? (budget ?? 0) : null,
			billingAccount: provider === 'GROK' ? billingAccount.trim() : null,
			shared: share
		};
		try {
			apply(
				editing
					? await api.put<AiSettings>(`/api/ai/connections/${editing}`, body)
					: await api.post<AiSettings>('/api/ai/connections', body)
			);
			editing = null;
			msg = { ok: true, text: 'Saved.' };
		} catch (err) {
			formMsg = errorText(err);
		}
	}

	function toggle(c: AiConnection) {
		run(() =>
			api.put<AiSettings>(`/api/ai/connections/${c.id}`, {
				provider: c.provider,
				model: c.model,
				apiKey: null,
				baseUrl: c.baseUrl,
				keyId: c.keyId,
				region: c.region,
				enabled: !c.enabled,
				dailyLimit: c.dailyLimit ?? 0,
				limitPeriod: c.limitPeriod
			})
		);
	}

	async function checkCosts(c: AiConnection) {
		checkingCosts = c.id;
		try {
			apply(await api.post<AiSettings>(`/api/ai/connections/${c.id}/costs`));
		} catch (err) {
			msg = { ok: false, text: errorText(err) };
		} finally {
			checkingCosts = null;
		}
	}

	const usd = (v: number) => `$${v.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

	function move(c: AiConnection, dir: 'up' | 'down') {
		run(() => api.post<AiSettings>(`/api/ai/connections/${c.id}/move/${dir}`));
	}

	function remove(c: AiConnection) {
		if (!confirm(`Remove ${c.label} (${c.effectiveModel}) and its stored key?`)) return;
		run(() => api.del<AiSettings>(`/api/ai/connections/${c.id}`), 'Removed.');
	}

	async function test(c: AiConnection) {
		testing = c.id;
		tests[c.id] = {};
		try {
			tests[c.id] = { rating: await api.post<Rating>(`/api/ai/connections/${c.id}/test`) };
		} catch (err) {
			tests[c.id] = { error: errorText(err) };
		} finally {
			testing = null;
			// refresh pauses / errors
			api.get<AiSettings>('/api/ai/settings').then(apply).catch(() => {});
		}
	}

	/** time today, otherwise date + time */
	const when = (iso: string) => {
		const d = new Date(iso);
		return d.toDateString() === new Date().toDateString()
			? d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
			: d.toLocaleString([], { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
	};
	const time = (iso: string) => new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
</script>

<section class="panel" id="ai">
	<h2>AI news rating</h2>
	<p class="muted">
		Every press release, filing and news item with a ticker is read by AI and scored
		{#each [1, 2, 3, 4, 5] as n}<span class="scale s{n}">{n} {SCORE_LABEL[n].toLowerCase()}</span>{/each}
		with a one-line explanation. Ratings are shared: each item is rated once and everyone sees the rating. All usable AI
		services (yours and those other users share) take turns, each within its own limits; when one hits a limit or fails,
		the next one takes over. Keys are stored encrypted and billed by each provider to the key's owner.
	</p>
	{#if current}
		<div class="sharing">
			<p class="muted small">
				Rotation (set by an administrator):
				<strong>{rotation === 'ROUND_ROBIN' ? 'fair rotation over all usable services' : 'failover: your own services first, then shared ones'}</strong>.
				{#if isAdmin}<a href="/settings#ai-rotation">Change in Settings</a>{/if}
			</p>
			<h3>Shared by other users</h3>
			{#if current.sharedByOthers.length === 0}
				<p class="muted small">Nobody else shares an AI service right now.</p>
			{:else}
				<ul class="shared">
					{#each current.sharedByOthers as o}
						<li>
							<strong>{o.owner}</strong> shares <span>{o.label}</span>
							{#if o.status}<span class="tag warn" title={o.status}>{o.status}</span>{:else}<span class="tag ok">active</span>{/if}
						</li>
					{/each}
				</ul>
			{/if}
		</div>

		<h3>Your AI services</h3>
		{#if current.connections.length === 0}
			<p class="muted">No AI service yet. Add one to start rating news.</p>
		{:else}
			<ol class="conns">
				{#each current.connections as c, i (c.id)}
					<li class:off={!c.enabled}>
						<div class="head">
							<span class="order">{i + 1}</span>
							<strong>{c.label}</strong>
							<span class="muted mono">{c.effectiveModel}</span>
							{#if c.shared}<span class="tag" title="Other users' rating runs may use it too (your key pays, your limits apply)">shared</span>
							{:else}<span class="tag" title="Used only for news in your own scope">private</span>{/if}
							{#if !c.enabled}<span class="tag">off</span>
							{:else if c.usage.level === 'EXHAUSTED'}<span class="tag bad" title={c.usage.text ?? ''}>{c.usage.ownLimit ? 'your limit reached' : 'used up'}{c.usage.until ? ` until ${when(c.usage.until)}` : ''}</span>
							{:else if c.pausedUntil}<span class="tag warn" title={c.lastError ?? ''}>paused until {time(c.pausedUntil)}</span>
							{:else if c.usage.level === 'HIGH'}<span class="tag warn" title="Used much less until the quota resets">{c.usage.percent} % used</span>
							{:else}<span class="tag ok">active</span>{/if}
							<span class="muted small">{c.usedToday} rated today</span>
						</div>
						{#if c.usage.percent != null}
							<div class="usage" title={c.usage.text ?? ''}>
								<div class="bar"><div class="fill {c.usage.level.toLowerCase()}" style="width: {Math.max(2, c.usage.percent)}%"></div></div>
								<span class="small muted">{c.usage.text}{c.usage.until && c.usage.level !== 'EXHAUSTED' ? ` · resets ${when(c.usage.until)}` : ''}</span>
							</div>
						{:else if c.usage.level === 'EXHAUSTED' && c.usage.text}
							<p class="error small">{c.usage.text}{c.usage.until ? ` · tried again ${when(c.usage.until)}` : ''}</p>
						{/if}
						<div class="actions">
							<button class="small" onclick={() => move(c, 'up')} disabled={i === 0} title="Move up">↑</button>
							<button class="small" onclick={() => move(c, 'down')} disabled={i === current.connections.length - 1} title="Move down">↓</button>
							<button class="small" onclick={() => toggle(c)}>{c.enabled ? 'Switch off' : 'Switch on'}</button>
							<button class="small" onclick={() => openForm(c)}>Edit</button>
							<button class="small" onclick={() => test(c)} disabled={testing !== null}>{testing === c.id ? 'Testing…' : 'Test'}</button>
							<button class="small ghost" onclick={() => remove(c)}>Remove</button>
						</div>
						{#if c.cost}
							<p class="small muted cost">
								Account:
								{#if c.cost.monthUsd != null}{usd(c.cost.monthUsd)} this month{c.monthlyBudget ? ` of ${usd(c.monthlyBudget)} budget` : ''}{/if}
								{#if c.cost.creditLeftUsd != null}{c.cost.monthUsd != null ? ' · ' : ''}{usd(c.cost.creditLeftUsd)} credit left{/if}
								{#if c.cost.checkedAt}<span> · checked {when(c.cost.checkedAt)}</span>{:else}<span>not checked yet</span>{/if}
								<button class="small ghost" onclick={() => checkCosts(c)} disabled={checkingCosts !== null}>
									{checkingCosts === c.id ? 'Checking…' : 'Check costs'}
								</button>
							</p>
							{#if c.cost.error}<p class="error small">Cost check: {c.cost.error}</p>{/if}
						{/if}
						{#if c.lastError && !tests[c.id]?.rating}<p class="error small">Last error: {c.lastError}</p>{/if}
						{#if tests[c.id]?.rating}
							{@const r = tests[c.id].rating!}
							<p class="test"><RatingBadge rating={r} /> {r.summary} <span class="muted">({r.model})</span></p>
						{/if}
						{#if tests[c.id]?.error}<p class="error small">{tests[c.id].error}</p>{/if}
					</li>
				{/each}
			</ol>
		{/if}

		{#if editing === null}
			<button class="spaced" onclick={() => openForm(null)} disabled={current.connections.length >= 12}>+ Add AI service</button>
		{:else}
			<form class="add" onsubmit={saveConnection}>
				<h3>{editing ? 'Edit AI service' : 'Add AI service'}</h3>
				<div class="grid-form">
					<label>Service
						<select bind:value={provider} onchange={changeProvider}>
							{#each current.providers as p (p.id)}
								<option value={p.id} disabled={p.id === 'LOCAL' && !isAdmin}>{p.label}{p.id === 'LOCAL' && !isAdmin ? ' (admin only)' : ''}</option>
							{/each}
						</select>
					</label>
					{#if info?.usesAwsCredentials}
						<label>AWS access key ID
							<input bind:value={keyId} placeholder="AKIA…" maxlength="128" autocomplete="off" spellcheck="false" />
						</label>
						<label>Region
							<select bind:value={region}>{#each info.regions as r}<option>{r}</option>{/each}</select>
						</label>
					{/if}
					{#if info?.needsKey}
						<label>{info.usesAwsCredentials ? 'AWS secret access key' : 'API key'}
							<SecretInput bind:value={apiKey}
								placeholder={sameProvider && editedConn?.keyConfigured ? `stored ${editedConn.keyHint ?? ''} – type to replace` : 'paste key'} />
							{#if KEY_LINKS[provider]}<small class="muted">Get one at <a href={KEY_LINKS[provider][1]} target="_blank" rel="noreferrer">{KEY_LINKS[provider][0]}</a></small>{/if}
						</label>
					{/if}
					{#if info && !info.usesAwsCredentials}
						<div class="field">
							<span class="flabel">Model</span>
							{#if modelOptions && modelsFor === provider}
								<select value={customModel ? OTHER : model} onchange={pickModel}>
									{#if !modelOptions.some((m) => m.id === '' || m.id === info.defaultModel)}
										<option value="">Default ({info.defaultModel})</option>
									{/if}
									{#each modelOptions as m (m.id)}
										<option value={m.id}>{m.label === m.id ? m.id : `${m.label} – ${m.id}`}</option>
									{/each}
									<option value={OTHER}>Other model ID…</option>
								</select>
							{/if}
							{#if !modelOptions || modelsFor !== provider || customModel}
								<input bind:value={model} placeholder={info.defaultModel ?? ''} maxlength="100" name="ai-model-id"
									autocomplete="off" autocapitalize="off" spellcheck="false" data-1p-ignore data-lpignore="true" data-bwignore data-form-type="other" />
							{/if}
							{#if LISTABLE.includes(provider)}
								<span class="row models">
									<button type="button" class="small" onclick={loadModels}
										disabled={modelsLoading || (provider !== 'BRAVE' && !apiKey.trim() && !(sameProvider && editedConn?.keyConfigured))}>
										{modelsLoading ? 'Checking…' : modelOptions && modelsFor === provider ? 'Check again' : 'Check available models'}
									</button>
									{#if modelOptions && modelsFor === provider && provider !== 'BRAVE'}<small class="muted">{modelOptions.length} available for this key</small>{/if}
								</span>
							{/if}
							{#if modelsError}<small class="error">{modelsError}</small>{/if}
							{#if provider === 'GEMINI'}<small class="muted">Empty or <code>auto</code>: the newest stable Gemini Flash model your key can use.</small>{/if}
							{#if provider === 'BRAVE'}<small class="muted">Brave offers exactly these two models; there is no list to check.</small>{/if}
						</div>
					{/if}
					{#if info?.usesBaseUrl}
						<label>Server URL (OpenAI-compatible)
							<input bind:value={baseUrl} placeholder={info.defaultBaseUrl ?? ''} maxlength="255" />
							<small class="muted">Ollama on this computer: {info.defaultBaseUrl}. LM Studio: http://host.docker.internal:1234/v1</small>
						</label>
						{#if !sameProvider || !editedConn?.keyConfigured}
							<label>API key (if the server needs one)
								<SecretInput bind:value={apiKey} />
							</label>
						{/if}
					{/if}
					<label>Own limit (optional)
						<span class="row limit">
							<input type="number" min="0" max="1000000" bind:value={ownLimit} placeholder="none" />
							<select bind:value={limitPeriod}>
								<option value="DAY">per day</option>
								<option value="MONTH">per month</option>
							</select>
						</span>
						<small class="muted">the free plan's quota of this key: from 80 % it is used much less, at 100 % it is left out until the
							next day / month. Limits the service reports itself are tracked automatically.</small>
					</label>
				</div>
				{#if info?.costApi && ADMIN_LINKS[provider]}
					{@const a = ADMIN_LINKS[provider]}
					<fieldset class="costs">
						<legend>Cost tracking (optional)</legend>
						<p class="muted small">
							A normal API key can't see what the account has spent; the {a[0].toLowerCase()} can. With it the app reads the
							account's costs every 30 minutes{provider === 'GROK' ? ' and the prepaid credit left' : ''} and shows them as usage
							against the budget: yellow from 80 %, left out at 100 % until next month. It counts the
							<strong>whole account</strong>, not only this app.{provider === 'ANTHROPIC' ? ' Claude reports costs with a delay of about 4 hours (up to 24).' : ''}
							The {a[0].toLowerCase()} can read and manage the whole account: it is stored encrypted and used only for this.
						</p>
						<div class="grid-form">
							<label>{a[0]}
								<SecretInput bind:value={adminKey}
									placeholder={sameProvider && editedConn?.adminKeyConfigured && !dropAdminKey ? `stored ${editedConn.adminKeyHint ?? ''} – type to replace` : 'optional'} />
								<small class="muted">Create one at <a href={a[2]} target="_blank" rel="noreferrer">{a[1]}</a></small>
								{#if sameProvider && editedConn?.adminKeyConfigured}
									<span class="check"><input type="checkbox" bind:checked={dropAdminKey} /> delete the stored {a[0].toLowerCase()}</span>
								{/if}
							</label>
							<label>Monthly budget (USD)
								<input type="number" min="0" max="1000000" step="0.01" bind:value={budget} placeholder="none" />
								<small class="muted">{provider === 'GROK' ? 'empty: usage = spent ÷ (spent + credit left)' : 'needed for the usage bar'}</small>
							</label>
							{#if provider === 'GROK'}
								<label>Team ID
									<input bind:value={billingAccount} placeholder="found from the key" maxlength="64" autocomplete="off" spellcheck="false" />
									<small class="muted">console.x.ai → Settings → Team, if it isn't found automatically</small>
								</label>
							{/if}
						</div>
					</fieldset>
				{/if}
				{#if provider === 'BRAVE'}
					<p class="muted hint">
						Brave AI answers from a live web search (the AI behind Brave Search). Uses the official Answers API; needs a key
						with the <strong>Answers plan</strong>. Each rating runs one web search, billed by Brave. Its answer format can't be
						enforced, so now and then an item is handed to your next service.
					</p>
				{:else if provider === 'COMPREHEND'}
					<p class="muted hint">
						Amazon Comprehend measures the <em>tone</em> of a release, not its effect on the stock, and writes no summary.
						Offerings, reverse splits and delisting notices are capped at <strong>2 negative</strong>. Use an IAM user with
						only the <code>comprehend:DetectSentiment</code> permission.
					</p>
				{:else if provider === 'HUGGINGFACE'}
					<p class="muted hint">
						Hugging Face routes your request to a partner that serves the chosen open model. Use a token with the permission
						<em>Make calls to Inference Providers</em>. The free account includes only about <strong>$0.10 per month</strong>
						(PRO: $2 plus pay-as-you-go); when it is used up, Hugging Face answers 402 and the service is left out until the next
						month. Only models that a provider serves appear in the list.
					</p>
				{:else if provider === 'QWEN'}
					<p class="muted hint">
						Alibaba Cloud Model Studio, international region (Singapore). New accounts get a free quota per model (typically
						1 million tokens, valid for a limited time); switch on <em>Free quota only</em> in Model Studio to never be billed:
						the service is then left out when a model's quota is used up.
					</p>
				{:else if provider === 'OPENROUTER'}
					<p class="muted hint">
						OpenRouter gives one key and one prepaid balance for models of many labs (OpenAI, Anthropic, Google, DeepSeek,
						Meta …). Models whose id ends in <code>:free</code> cost nothing but are limited per day (more after buying
						credit); when the limit or the credit is used up, the service is left out until midnight UTC or until you top up.
						Set a credit limit on the key in OpenRouter to cap spending.
					</p>
				{:else if provider === 'GROK'}
					<p class="muted hint">
						xAI's Grok, billed from prepaid credit. <code>grok-4.3</code> is the cheaper choice for rating news;
						<code>grok-4.7</code> is xAI's most capable model.
					</p>
				{:else if provider === 'ANTHROPIC'}
					<p class="muted hint">
						Claude Opus 5.5 gives the most careful reading; Claude Haiku 5.5 (<code>claude-haiku-5-5</code>) is much cheaper
						for high volumes.
					</p>
				{/if}
				<label class="check share">
					<input type="checkbox" bind:checked={share} />
					<span>
						Share with other users
						<small class="muted">
							Their rating runs may use this service too, in the rotation with everyone's. Your key pays for those ratings,
							and the service's own limit and your daily limit still apply. Others see your name and the service, never the key.
						</small>
					</span>
				</label>
				<div class="row spaced">
					<button class="primary">{editing ? 'Save' : 'Add'}</button>
					<button type="button" onclick={() => (editing = null)}>Cancel</button>
					{#if formMsg}<span class="error">{formMsg}</span>{/if}
				</div>
			</form>
		{/if}

		<form onsubmit={saveGeneral}>
			<h3 class="spaced">Rating</h3>
			<div class="grid-form">
				<label>Rate
					<select bind:value={scope}>
						<option value="ALL_TAGGED">all news with a ticker</option>
						<option value="MY_SYMBOLS">only my watchlist + scanner leaders</option>
					</select>
				</label>
				<label>Daily limit of your services, also for others' runs (items)
					<input type="number" min="1" max="5000" bind:value={dailyLimit} />
					<small class="muted">{current.usedToday} rated today (UTC)</small>
				</label>
				<label class="check"><input type="checkbox" bind:checked={autoRate} /> Rate new items automatically</label>
			</div>
			{#if current.lastError}<p class="error small">{current.lastError}</p>{/if}
			<div class="row spaced">
				<button class="primary">Save</button>
				{#if msg}<span class={msg.ok ? 'ok' : 'error'}>{msg.text}</span>{/if}
			</div>
		</form>
	{:else if msg}
		<p class="error">{msg.text}</p>
	{/if}
</section>

<style>
	h3 {
		font-size: 14px;
		margin: 14px 0 8px;
	}
	.spaced {
		margin-top: 12px;
	}
	.conns {
		list-style: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}
	.conns li {
		border: 1px solid #232b38;
		border-radius: 6px;
		padding: 8px 10px;
	}
	.conns li.off {
		opacity: 0.6;
	}
	.head {
		display: flex;
		align-items: center;
		gap: 8px;
		flex-wrap: wrap;
	}
	.order {
		width: 20px;
		height: 20px;
		border-radius: 50%;
		background: #232b38;
		display: grid;
		place-items: center;
		font-size: 11px;
	}
	.actions {
		display: flex;
		gap: 6px;
		flex-wrap: wrap;
		margin-top: 6px;
	}
	.tag {
		font-size: 11px;
		padding: 1px 6px;
		border-radius: 4px;
		background: #2a3140;
	}
	.tag.ok {
		background: rgba(34, 197, 94, 0.18);
		color: #22c55e;
	}
	.tag.bad {
		background: rgba(239, 68, 68, 0.18);
		color: #ef4444;
	}
	fieldset.costs {
		border: 1px solid var(--border, #333);
		border-radius: 6px;
		padding: 0.5rem 0.75rem;
		margin-top: 0.75rem;
	}
	.cost button {
		margin-left: 0.4rem;
	}
	.usage {
		display: flex;
		align-items: center;
		gap: 8px;
		margin-top: 6px;
	}
	.bar {
		width: 140px;
		height: 6px;
		border-radius: 3px;
		background: #232b38;
		overflow: hidden;
		flex: none;
	}
	.fill {
		height: 100%;
		background: #22c55e;
	}
	.fill.high {
		background: #f59e0b;
	}
	.fill.exhausted {
		background: #ef4444;
	}
	.limit {
		gap: 6px;
	}
	.limit input {
		width: 110px;
	}
	.tag.warn {
		background: rgba(245, 158, 11, 0.18);
		color: #f59e0b;
	}
	.add {
		border: 1px solid #232b38;
		border-radius: 6px;
		padding: 4px 12px 12px;
		margin-top: 12px;
	}
	.shared {
		margin: 4px 0 0;
		padding-left: 18px;
		display: grid;
		gap: 4px;
	}
	.share {
		align-items: flex-start;
	}
	.share input {
		margin-top: 3px;
	}
	.share small {
		display: block;
	}
	.sharing {
		margin: 6px 0 4px;
		padding: 8px 10px;
		border: 1px solid #232b38;
		border-radius: 6px;
	}
	.field {
		display: flex;
		flex-direction: column;
		gap: 3px;
	}
	.flabel {
		font-size: 12px;
		color: var(--muted);
	}
	.models {
		gap: 8px;
		align-items: center;
		margin-top: 2px;
	}
	.hint {
		font-size: 12px;
		margin: 10px 0 0;
	}
	.small {
		font-size: 12px;
	}
	.test {
		margin: 6px 0 0;
		display: flex;
		gap: 8px;
		align-items: center;
	}
	small {
		display: block;
		margin-top: 3px;
		font-size: 11px;
	}
	.scale {
		font-size: 11px;
		padding: 0 6px;
		border-radius: 999px;
		margin: 0 2px;
		white-space: nowrap;
	}
	.s5 {
		background: rgba(34, 197, 94, 0.22);
		color: #4ade80;
	}
	.s4 {
		background: rgba(34, 197, 94, 0.1);
		color: #86efac;
	}
	.s3 {
		background: rgba(125, 136, 153, 0.15);
	}
	.s2 {
		background: rgba(239, 68, 68, 0.1);
		color: #fca5a5;
	}
	.s1 {
		background: rgba(239, 68, 68, 0.22);
		color: #f87171;
	}
</style>
