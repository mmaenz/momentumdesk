export interface User {
	id: number;
	username: string;
	email: string;
	displayName: string;
	role: string;
	timezone: string;
	/** set for accounts added or reset with ./setup.sh users: the app is locked until the password is changed */
	mustChangePassword: boolean;
	/** an administrator reset the password, which deleted the stored broker API keys: they must be entered again */
	credentialsNotice: boolean;
}

export interface Settings {
	minPrice: number;
	maxPrice: number;
	maxFloatMillions: number;
	minRelVolume: number;
	minChangePct: number;
	minVolume: number;
	requireNews: boolean;
	soundAlerts: boolean;
	hotkeysEnabled: boolean;
	liveTradingEnabled: boolean;
	riskPerTrade: number;
	rewardRiskRatio: number;
	defaultStopCents: number;
	defaultBrokerAccountId: number | null;
	/** money amounts and prices are shown in this currency; price range, risk and stop distance are entered in it */
	currency: 'EUR' | 'USD';
}

export interface ScanCandidate {
	symbol: string;
	companyName: string | null;
	price: number;
	prevClose: number;
	changePct: number;
	gapPct: number;
	change5mPct: number | null;
	volume: number;
	avgVolume: number | null;
	relVolume: number | null;
	floatShares: number | null;
	floatSource: string | null;
	dayHigh: number;
	dayLow: number;
	nearHighOfDay: boolean;
	newsId: number | null;
	newsTitle: string | null;
	newsUrl: string | null;
	newsSource: string | null;
	newsTime: string | null;
	score: number;
}

export interface Pillars {
	price: boolean;
	change: boolean;
	relVolume: boolean;
	lowFloat: boolean;
	news: boolean;
}

export interface ScanRow {
	c: ScanCandidate;
	pillars: Pillars;
	pillarCount: number;
	recommended: boolean;
}

export interface ScanResponse {
	preset: string;
	updatedAt: string | null;
	session: string;
	error: string | null;
	universe: number;
	rows: ScanRow[];
}

export interface Preset {
	id: string;
	label: string;
	description: string;
}

export interface Bar {
	t: string;
	o: number;
	h: number;
	l: number;
	c: number;
	v: number;
	vw: number;
	/** from the price recorder's history (stored after a press release), not the broker's live data */
	recorded?: boolean;
}

/** Latest quote from the selected broker's market (GET /api/market/quote). Prices in USD; 0 = not provided. */
export interface Snapshot {
	symbol: string;
	lastPrice: number;
	lastTradeTime: string | null;
	bid: number;
	ask: number;
	dailyBar: Bar | null;
	prevDailyBar: Bar | null;
	minuteBar: Bar | null;
}

export interface Trade {
	symbol: string;
	price: number;
	size: number;
	time: string;
}

export type NewsKind = 'PRESS_RELEASE' | 'NEWS' | 'FILING' | 'REGULATORY' | 'HALT';

/** AI rating by the signed-in user's provider. score 1 very negative … 5 very positive; null = not rateable. */
export interface Rating {
	newsId: number | null;
	score: number | null;
	label: string | null;
	catalyst: string | null;
	summary: string | null;
	error: string | null;
	provider: string;
	model: string | null;
	createdAt: string | null;
	/** the item's shared rating (made once by some user's AI, seen by everyone) instead of the viewer's own */
	shared: boolean;
}

export interface NewsItem {
	id: number;
	source: string;
	sourceId: string | null;
	kind: NewsKind;
	title: string;
	url: string;
	summary: string | null;
	symbols: string[];
	publishedAt: string;
	rating: Rating | null;
	/** price recording started by this item: running, ended, or none */
	recording?: 'RECORDING' | 'RECORDED' | null;
}

export interface NewsSource {
	id: string;
	name: string;
	description: string;
	enabled: boolean;
	unavailable: string | null;
	intervalSeconds: number;
	lastRun: string | null;
	lastSuccess: string | null;
	lastError: string | null;
	lastItems: number;
	added: number;
}

export type AiProviderId =
	| 'COMPREHEND'
	| 'ANTHROPIC'
	| 'OPENAI'
	| 'GEMINI'
	| 'GROK'
	| 'HUGGINGFACE'
	| 'QWEN'
	| 'OPENROUTER'
	| 'BRAVE'
	| 'LOCAL';

export interface AiProviderInfo {
	id: AiProviderId;
	label: string;
	defaultModel: string | null;
	needsKey: boolean;
	usesBaseUrl: boolean;
	usesAwsCredentials: boolean;
	models: string[];
	defaultBaseUrl: string | null;
	regions: string[];
	/** an admin / management key can read the account's costs (Claude, ChatGPT, Grok) */
	costApi: boolean;
}

/** One configured AI service; a user can have several, used in turn. */
export interface AiConnection {
	id: number;
	provider: AiProviderId;
	label: string;
	model: string | null;
	effectiveModel: string;
	keyConfigured: boolean;
	keyHint: string | null;
	baseUrl: string | null;
	keyId: string | null;
	region: string | null;
	enabled: boolean;
	position: number;
	/** own cap (e.g. a free plan's quota) per limitPeriod, null = none */
	dailyLimit: number | null;
	limitPeriod: 'DAY' | 'MONTH';
	usedToday: number;
	usage: AiUsage;
	pausedUntil: string | null;
	lastError: string | null;
	lastErrorAt: string | null;
	adminKeyConfigured: boolean;
	adminKeyHint: string | null;
	/** USD per month, null = none */
	monthlyBudget: number | null;
	/** xAI team ID */
	billingAccount: string | null;
	/** null = no admin key */
	cost: AiCost | null;
	/** other users' rating runs may use it too (your key pays, your limits apply) */
	shared: boolean;
}

/** An AI service another user shares with everyone; status null = usable right now. */
export interface SharedAi {
	owner: string;
	label: string;
	status: string | null;
}

/** What the provider's cost API reported for the whole account (USD). */
export interface AiCost {
	monthUsd: number | null;
	creditLeftUsd: number | null;
	checkedAt: string | null;
	error: string | null;
}

/**
 * How much of a service's quota is used: own limit, quota reported by the provider (Brave headers), a daily
 * free-tier limit named in an error (Gemini), or a quota / credit error. HIGH from 80 %: used much less.
 * EXHAUSTED: left out until `until`.
 */
export interface AiUsage {
	percent: number | null;
	level: 'OK' | 'HIGH' | 'EXHAUSTED';
	text: string | null;
	until: string | null;
	/** true: the level comes from the own limit set for this service, not from the provider */
	ownLimit: boolean;
}

export type AiRotation = 'ROUND_ROBIN' | 'FAILOVER';

/** A model offered by the provider for the user's key (POST /api/ai/models). */
export interface AiModelOption {
	id: string;
	label: string;
}

export interface AiSettings {
	autoRate: boolean;
	scope: 'ALL_TAGGED' | 'MY_SYMBOLS';
	/** ratings per UTC day over all services */
	dailyLimit: number;
	/** instance setting (admin): how rating runs pick among all usable services */
	rotation: AiRotation;
	usedToday: number;
	lastError: string | null;
	lastErrorAt: string | null;
	connections: AiConnection[];
	/** services other users share with everyone */
	sharedByOthers: SharedAi[];
	providers: AiProviderInfo[];
}

export type BrokerType = 'ALPACA' | 'IBKR';

export interface BrokerAccount {
	id: number;
	type: BrokerType;
	label: string;
	paper: boolean;
	apiKeyHint: string | null;
	ibkrAccountId: string | null;
	gatewayUrl: string | null;
}

export interface AccountInfo {
	accountId: string;
	currency: string;
	equity: number | null;
	cash: number | null;
	buyingPower: number | null;
	status: string;
}

export interface Position {
	symbol: string;
	qty: number;
	avgPrice: number;
	marketPrice: number;
	marketValue: number;
	unrealizedPnl: number;
}

export interface BrokerOrder {
	id: string;
	parentId: string | null;
	symbol: string;
	side: string;
	qty: number;
	type: string;
	limitPrice: number | null;
	stopPrice: number | null;
	status: string;
	createdAt: string | null;
}

export interface OrderRecord {
	id: number;
	brokerAccountId: number;
	brokerOrderId: string | null;
	symbol: string;
	side: string;
	qty: number;
	orderType: string;
	limitPrice: number | null;
	stopLoss: number | null;
	takeProfit: number | null;
	status: string;
	message: string | null;
	createdAt: string;
}

export interface JournalEntry {
	id: number;
	symbol: string;
	side: 'LONG' | 'SHORT';
	qty: number;
	entryPrice: number;
	exitPrice: number | null;
	entryTime: string;
	exitTime: string | null;
	setup: string | null;
	notes: string | null;
	fees: number;
	source: string | null;
	/** USD, as traded */
	pnl: number | null;
	/** the *Converted fields are in `currency`, each leg at the ECB rate of its date (same as the tax report) */
	currency: 'EUR' | 'USD';
	pnlConverted: number | null;
	feesConverted: number | null;
	entryPriceConverted: number;
	exitPriceConverted: number | null;
}

export interface TaxSummary {
	trades: number;
	wins: number;
	losses: number;
	breakeven: number;
	winRate: number | null;
	proceeds: number;
	cost: number;
	fees: number;
	gains: number;
	lossesTotal: number;
	net: number;
	shortTermNet: number;
	longTermNet: number;
	largestWin: number | null;
	largestLoss: number | null;
}

export interface TaxReport {
	year: number;
	currency: 'USD' | 'EUR';
	timezone: string;
	summary: TaxSummary;
	months: { month: number; trades: number; gains: number; losses: number; net: number }[];
	openTrades: number;
	fxNote: string | null;
	/** paper (simulated) trades are in the report; paperTrades: closed in the year (left out unless included) */
	paperIncluded: boolean;
	paperTrades: number;
}

export interface ImportResult {
	fills: number;
	added: number;
	updated: number;
	removed: number;
	openPositions: number;
	skippedFractional: number;
}

export interface JournalStats {
	trades: number;
	closed: number;
	wins: number;
	losses: number;
	winRate: number | null;
	totalPnl: number;
	avgWin: number | null;
	avgLoss: number | null;
	profitFactor: number | null;
	largestWin: number | null;
	largestLoss: number | null;
	currency: 'EUR' | 'USD';
	/** set when ECB rates were unavailable and amounts are in USD */
	conversionError: string | null;
}

export interface PriceAlert {
	id: number;
	symbol: string;
	direction: 'ABOVE' | 'BELOW';
	price: number;
	active: boolean;
	triggeredAt: string | null;
}

export interface WatchlistItem {
	id: number;
	symbol: string;
	note: string | null;
	createdAt: string | null;
	/** USD price when added, last price and the change since then (null: unknown) */
	addedPrice: number | null;
	lastPrice: number | null;
	changePct: number | null;
}

export interface SystemStatus {
	initialized: boolean;
	session: string;
	marketDataConfigured: boolean;
	streamStatus: string;
	streamSymbols: string[];
	scannerUpdatedAt: string | null;
	scannerError: string | null;
	scannerUniverse: number;
	secDirectoryLoaded: boolean;
	newsFeedErrors: Record<string, string>;
	snapshotFeed: string;
	browserConnections: number;
}

export interface ApiKeyView {
	name: string;
	label: string;
	secret: boolean;
	configured: boolean;
	hint: string | null;
	source: 'settings' | 'environment' | null;
}

export interface Levels {
	entry?: number | null;
	stop?: number | null;
	target?: number | null;
}
