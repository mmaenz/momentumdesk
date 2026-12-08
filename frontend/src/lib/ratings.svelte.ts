import { api } from './api';
import { subscribe } from './stream.svelte';
import type { AiSettings, Rating } from './types';

/**
 * The AI ratings the signed-in user sees, by news id: their own (/user/queue/news-ratings) or the shared ones
 * (/topic/news-ratings, each item rated once for everyone). An own rating is never replaced by a shared one.
 */
export const ratings = $state<{ byNews: Record<number, Rating>; enabled: boolean }>({
	byNews: {},
	/** at least one AI service is configured and switched on */
	enabled: false
});

let offs: (() => void)[] = [];

/** force: the user's explicit re-rate, which replaces whatever is shown */
export function put(r: Rating, force = false) {
	if (r.newsId == null) return;
	const cur = ratings.byNews[r.newsId];
	if (!force && r.shared && cur && !cur.shared) return;
	ratings.byNews[r.newsId] = r;
}

/** Called once after sign-in. */
export async function startRatings() {
	stopRatings();
	offs = [
		subscribe('/user/queue/news-ratings', (r: Rating) => put(r)),
		subscribe('/topic/news-ratings', (r: Rating) => put(r))
	];
	try {
		const [recent, settings] = await Promise.all([
			api.get<Rating[]>('/api/ai/ratings/recent'),
			api.get<AiSettings>('/api/ai/settings')
		]);
		recent.forEach((r) => put(r));
		ratings.enabled = settings.connections.some((c) => c.enabled);
	} catch {
		/* AI rating is optional */
	}
}

export function stopRatings() {
	offs.forEach((f) => f());
	offs = [];
	ratings.byNews = {};
	ratings.enabled = false;
}

export async function rateNow(newsId: number): Promise<Rating> {
	const r = await api.post<Rating>(`/api/ai/rate/${newsId}`);
	put(r, true);
	return r;
}

export const SCORE_LABEL: Record<number, string> = {
	1: 'Very negative',
	2: 'Negative',
	3: 'Neutral',
	4: 'Positive',
	5: 'Very positive'
};

export const CATALYST_LABEL = (c: string | null) =>
	c ? c.replace('_', ' / ').replaceAll('_', ' ').toLowerCase().replace('fda', 'FDA').replace(' ai ', ' AI ') : '';
