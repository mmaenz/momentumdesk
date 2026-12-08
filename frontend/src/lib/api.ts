import { auth, logout } from './auth.svelte';

export class ApiError extends Error {
	constructor(
		public status: number,
		message: string
	) {
		super(message);
	}
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
	const headers: Record<string, string> = {};
	if (body !== undefined) headers['Content-Type'] = 'application/json';
	if (auth.token) headers['Authorization'] = `Bearer ${auth.token}`;
	const res = await fetch(path, {
		method,
		headers,
		body: body === undefined ? undefined : JSON.stringify(body)
	});
	if (res.status === 401 && auth.token) {
		logout();
		location.href = '/login';
	}
	// 423: the broker keys are locked (signed out elsewhere, window closed for a while, server restarted)
	if (res.status === 423 && auth.token) {
		logout();
		location.href = '/login?locked=1';
	}
	const text = await res.text();
	let data: any = null;
	try {
		data = text ? JSON.parse(text) : null;
	} catch {
		data = { error: text };
	}
	if (!res.ok) {
		// {"error": ...} from our handlers, or Micronaut's default error body (validation, binding)
		const msg = data?.error ?? data?._embedded?.errors?.map((e: any) => e.message).join('; ') ?? data?.message;
		throw new ApiError(res.status, msg || `${res.status} ${res.statusText}`);
	}
	return data as T;
}

export const api = {
	get: <T>(path: string) => request<T>('GET', path),
	post: <T>(path: string, body?: unknown) => request<T>('POST', path, body ?? {}),
	put: <T>(path: string, body: unknown) => request<T>('PUT', path, body),
	del: <T>(path: string) => request<T>('DELETE', path)
};

/** Downloads an authenticated file (PDF, CSV) and hands it to the browser's save dialog. */
export async function download(path: string, fallbackName: string) {
	const res = await fetch(path, { headers: auth.token ? { Authorization: `Bearer ${auth.token}` } : {} });
	if (!res.ok) {
		let msg = `${res.status} ${res.statusText}`;
		try {
			const data = await res.json();
			msg = data?.error ?? data?.message ?? msg;
		} catch {
			/* not JSON */
		}
		throw new ApiError(res.status, msg);
	}
	const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') ?? '')?.[1] ?? fallbackName;
	const url = URL.createObjectURL(await res.blob());
	const a = document.createElement('a');
	a.href = url;
	a.download = name;
	document.body.appendChild(a);
	a.click();
	a.remove();
	setTimeout(() => URL.revokeObjectURL(url), 10000);
}

export function errorText(e: unknown): string {
	return e instanceof Error ? e.message : String(e);
}
