<!--
  API keys and broker secrets. Not a real password field: browsers and password managers treat every
  type="password" as a login and offer saved passwords there and in the text field before it (e.g. the model).
  The value is masked with CSS instead; browsers without -webkit-text-security fall back to type="password".
-->
<script lang="ts">
	let {
		value = $bindable(''),
		placeholder = '',
		required = false,
		id = undefined
	}: { value?: string; placeholder?: string; required?: boolean; id?: string } = $props();

	let shown = $state(false);
	const cssMask = typeof CSS !== 'undefined' && CSS.supports('-webkit-text-security', 'disc');
</script>

<span class="secret">
	<input
		{id}
		type={shown || cssMask ? 'text' : 'password'}
		class:masked={!shown}
		bind:value
		{placeholder}
		{required}
		name="api-secret"
		autocomplete="off"
		autocapitalize="off"
		spellcheck="false"
		data-1p-ignore
		data-lpignore="true"
		data-bwignore
		data-form-type="other"
	/>
	<button type="button" class="ghost small" onclick={() => (shown = !shown)} title={shown ? 'Hide' : 'Show'}>{shown ? 'Hide' : 'Show'}</button>
</span>

<style>
	.secret {
		display: flex;
		gap: 6px;
		align-items: center;
	}
	.secret input {
		flex: 1;
		min-width: 0;
	}
	.masked {
		-webkit-text-security: disc;
	}
</style>
