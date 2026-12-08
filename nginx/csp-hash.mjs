// Docker build step: writes nginx/security_headers.inc with a Content-Security-Policy that allows exactly the
// inline bootstrap script of this build (SvelteKit generates it; its content changes on every build) and nothing else.
import { readFileSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';

const [html, out] = process.argv.slice(2);
const page = readFileSync(html, 'utf8');
const hashes = [...page.matchAll(/<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(
	(m) => `'sha256-${createHash('sha256').update(m[1], 'utf8').digest('base64')}'`
);
if (hashes.length === 0) throw new Error('no inline script found in ' + html + ' (did the SvelteKit output change?)');

const csp = [
	"default-src 'self'",
	`script-src 'self' ${hashes.join(' ')}`,
	// Svelte style="" attributes and the chart library set inline styles
	"style-src 'self' 'unsafe-inline'",
	"img-src 'self' data:",
	"font-src 'self'",
	// REST and the WebSocket go to the same origin only
	"connect-src 'self'",
	"object-src 'none'",
	"base-uri 'self'",
	"form-action 'self'",
	"frame-ancestors 'none'"
].join('; ');

writeFileSync(
	out,
	`# generated at image build time by nginx/csp-hash.mjs: do not edit
add_header Content-Security-Policy "${csp}" always;
add_header X-Content-Type-Options nosniff always;
add_header X-Frame-Options DENY always;
add_header Referrer-Policy same-origin always;
add_header Permissions-Policy "camera=(), microphone=(), geolocation=(), payment=()" always;
`
);
console.log(`CSP with ${hashes.length} inline script hash(es) written to ${out}`);
