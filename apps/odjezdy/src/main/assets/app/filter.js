// Departure filter and walking time, set per stop: cfg.filters[<first stop id>] = { walk, lines, dests, platforms }.
// The arrays list what is HIDDEN, so a new line or destination shows up by itself. walk = minutes it takes to get to
// the stop: departures that cannot be caught any more are left out. Pure functions; board.js supplies depTime/platformOf.
'use strict';

const GROUPS = ['lines', 'dests', 'platforms'];
const MAX_WALK = 60;
const keyOf = (stop) => stop?.ids?.[0] || null;
const valuesOf = (d, platformOf) => ({ lines: String(d.line ?? ''), dests: String(d.destination || ''), platforms: platformOf(d) });

// a clean copy of whatever came from config.json or the admin page
function clean(p) {
  const walk = Math.max(0, Math.min(MAX_WALK, Math.round(Number(p?.walk)) || 0));
  const list = (a) => [...new Set((Array.isArray(a) ? a : []).filter((v) => typeof v === 'string' && v && v.length <= 120))].slice(0, 200);
  return { walk, lines: list(p?.lines), dests: list(p?.dests), platforms: list(p?.platforms) };
}
const prefsFor = (cfg) => clean(cfg?.filters?.[keyOf(cfg?.stop)]);
const isActive = (p) => p.walk > 0 || GROUPS.some((g) => p[g].length);

// store the prefs of the current stop; an empty filter is removed from the config
function store(cfg, prefs) {
  const key = keyOf(cfg.stop);
  if (!key) return;
  const all = { ...(cfg.filters || {}) }, p = clean(prefs);
  if (isActive(p)) all[key] = p; else delete all[key];
  cfg.filters = all;
}

// departures still worth showing at time `now`
function apply(deps, p, { depTime, platformOf }, now = Date.now()) {
  const earliest = p.walk ? now + p.walk * 60000 : now - 30000;
  const hidden = GROUPS.map((g) => [g, new Set(p[g])]).filter(([, s]) => s.size);
  return deps.filter((d) => {
    if (depTime(d) < earliest) return false;
    if (!hidden.length) return true;
    const v = valuesOf(d, platformOf);
    return !hidden.some(([g, s]) => s.has(v[g]));
  });
}

// what can be switched off at this stop: everything in the loaded departures plus what is already hidden
function options(deps, p, { platformOf }) {
  const out = {};
  const sets = Object.fromEntries(GROUPS.map((g) => [g, new Set(p[g])]));
  for (const d of deps) {
    const v = valuesOf(d, platformOf);
    for (const g of GROUPS) if (v[g]) sets[g].add(v[g]);
  }
  for (const g of GROUPS) {
    out[g] = [...sets[g]].sort((a, b) => a.localeCompare(b, 'cs', { numeric: true })).map((value) => ({ value, hidden: p[g].includes(value) }));
  }
  return out;
}

function toggle(p, group, value) {
  const list = p[group].includes(value) ? p[group].filter((v) => v !== value) : [...p[group], value];
  return clean({ ...p, [group]: list });
}

// short note for the status line, '' when nothing is filtered
function summary(p) {
  const parts = [];
  if (GROUPS.some((g) => p[g].length)) parts.push('filtr');
  if (p.walk) parts.push(`chůze ${p.walk} min`);
  return parts.join(', ');
}

module.exports = { GROUPS, MAX_WALK, clean, prefsFor, isActive, store, apply, options, toggle, summary };
