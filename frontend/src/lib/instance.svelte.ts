import type { SystemStatus } from './types';

/** Public instance state: whether the setup script has created the first administrator. */
export const instance = $state<{ loaded: boolean; initialized: boolean; error: boolean }>({
	loaded: false,
	initialized: false,
	error: false
});

export async function loadInstance() {
	try {
		const res = await fetch('/api/system/status');
		if (!res.ok) throw new Error(String(res.status));
		const s: SystemStatus = await res.json();
		instance.initialized = s.initialized;
		instance.error = false;
	} catch {
		instance.error = true;
	} finally {
		instance.loaded = true;
	}
}
