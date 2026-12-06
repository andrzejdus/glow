// The background recorder's journal (android/.../Background.java, note()): what happened to it and
// when, one "<ms since epoch> <text>" line per event. Diagnostics shows it, so a session that was
// not recorded can be traced to the step that did not happen.

export interface JournalEntry {
  t: number;
  text: string;
}

/**
 * The entries, newest first. How an earlier Glow process ended is written when the next one starts,
 * with the time it happened, so the lines are not in order as stored. Lines that do not parse are skipped.
 */
export function parseJournal(text: string): JournalEntry[] {
  const out: JournalEntry[] = [];
  for (const line of text.split('\n')) {
    const at = line.indexOf(' ');
    const t = Number(line.slice(0, at));
    if (at <= 0 || !Number.isFinite(t) || t <= 0 || at === line.length - 1) continue;
    out.push({ t, text: line.slice(at + 1) });
  }
  // Stable: events of the same millisecond stay in the order they were written, the later one first.
  return out.reverse().sort((a, b) => b.t - a.t);
}
