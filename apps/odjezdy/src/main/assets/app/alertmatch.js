'use strict';
// Whose line an alert is about. A number alone does not say it: line 450 runs in Ústí nad Labem (DÚK) and near Sedlčany
// (PID), and the closure of one has nothing to do with the other.

const FAMILY = { ARRIVA: 'DUK', MHDTEPLICE: 'DUK', DPMD: 'DUK' };
const system = (p) => { const x = String(p || '').toUpperCase().replace('Č', 'C').replace('Ú', 'U'); return FAMILY[x] || x; };
const TIMETABLE = 'JDF'; // rows of the national timetable do not say whose they are

// line numbers of the board (deps) that alert `a` may speak of
function linesOf(a, deps) {
  const from = system(a.provider), out = new Set(), foreign = new Set(), unsaid = new Set();
  let here = false;
  for (const d of deps) {
    const p = system(d.provider), l = String(d.line);
    if (p === from) { here = true; out.add(l); }
    else if (p === TIMETABLE) unsaid.add(l);
    else if (d.type === 'train' && from === 'DUK' && /^[ULT]\d+$/.test(l)) out.add(l); // DÚK's own names of trains, reported by ČD
    else foreign.add(l);
  }
  // a timetable row counts for a system that runs here, unless the same number is somebody else's at this stop
  if (here) for (const l of unsaid) if (!foreign.has(l)) out.add(l);
  return out;
}
// does the alert's line concern this departure
const concerns = (a, d, deps) => {
  const p = system(d.provider);
  return (p === system(a.provider) || p === TIMETABLE || d.type === 'train') && linesOf(a, deps).has(String(d.line));
};

module.exports = { system, linesOf, concerns };
