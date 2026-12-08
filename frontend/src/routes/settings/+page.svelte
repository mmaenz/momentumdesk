<script lang="ts">
	// administrators only: the layout sends everyone else to the dashboard before this page renders
	import ApiKeysPanel from '$lib/components/ApiKeysPanel.svelte';
	import AiRotationPanel from '$lib/components/AiRotationPanel.svelte';
	import RecorderSettingsPanel from '$lib/components/RecorderSettingsPanel.svelte';
	import DiscordSettingsPanel from '$lib/components/DiscordSettingsPanel.svelte';
</script>

<div class="page">
	<p class="muted intro">Settings for the whole instance and every user. Your own settings are under Profile.</p>
	<ApiKeysPanel />
	<AiRotationPanel />
	<RecorderSettingsPanel />
	<DiscordSettingsPanel />
</div>

<style>
	.intro {
		margin: 0 0 4px;
	}
</style>
