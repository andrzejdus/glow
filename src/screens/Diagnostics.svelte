<script lang="ts">
  import { fly } from 'svelte/transition';
  import Icon from '../components/Icon.svelte';
  import { background } from '../lib/background';
  import { conn, tap } from '../lib/connection.svelte';
  import type { DiagnosticValue } from '../lib/devices/types';
  import { clockTime } from '../lib/format';
  import { parseJournal, type JournalEntry } from '../lib/journal';
  import { locale } from '../lib/locale.svelte';

  let { onclose }: { onclose: () => void } = $props();

  /** A register change, or a mark the user set ("the LED just turned green"); both with the temperatures then. */
  type Change = { time: string; label: string; source: string; from: number | null; to: number | null; temps: string; mark?: boolean; regs?: string; unit?: string; scale?: number };

  let rows = $state<DiagnosticValue[]>([]);
  /** The values bits are compared against; set by the first reading and by "Mark as baseline". */
  let baseline = $state<Record<string, number | null>>({});
  let log = $state<Change[]>([]);
  let copied = $state(false);
  /** What happened to the background recorder, newest first; empty while background recording is off. */
  let journal = $state<JournalEntry[]>([]);
  background?.journal().then((r) => (journal = parseJournal(r.text)), () => undefined);
  // The day in the phone's language, as the session list has it.
  const stamp = (t: number) => `${new Date(t).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })} ${clockTime(t, locale.is24Hour, true)}`;
  /** Android ended Glow, or refused it something: the lines to look for. */
  const trouble = (text: string) => /process ended|would not/.test(text);

  const bits = Array.from({ length: 16 }, (_, i) => 15 - i);
  const clock = () => clockTime(Date.now(), locale.is24Hour, true);
  const temps = () => {
    const d = conn.device;
    const c = d?.currentTemp === undefined ? '–' : `${d.currentTemp.toFixed(1)} °C`;
    return `${c}, target ${d?.targetTemp ?? '–'} °C${d?.mode && d.mode !== 'normal' ? ` (${d.mode})` : ''}`;
  };
  /** A number with a unit as it is, or scaled with the raw value in hex too ("27.9 °C (0x0117)"); a register as hex. */
  const show = (v: number | null, unit?: string, scale?: number) =>
    !unit ? hex(v) : v === null ? '–' : scale ? `${scaled(v, scale)} ${unit} (${hex(v)})` : `${v} ${unit}`;
  const scaled = (v: number, scale: number) => (v * scale).toFixed(Math.max(0, -Math.floor(Math.log10(scale))));
  const hex = (v: number | null) => (v === null ? '–' : `0x${(v & 0xffff).toString(16).padStart(4, '0')}`);
  const bit = (v: number | null, i: number) => (v === null ? '·' : (v >> i) & 1 ? '1' : '0');
  const changed = (source: string, v: number | null, i: number) => {
    const b = baseline[source];
    return v !== null && b !== null && b !== undefined && ((v ^ b) >> i) & 1;
  };
  /** "bit 6 on, bit 2 off" */
  function flips(from: number | null, to: number | null) {
    if (from === null || to === null) return '';
    const out: string[] = [];
    for (let i = 15; i >= 0; i--) if (((from ^ to) >> i) & 1) out.push(`bit ${i} ${(to >> i) & 1 ? 'on' : 'off'}`);
    return out.join(', ');
  }

  // Read over and over while the screen is open, a second between passes; one read in flight at a time.
  $effect(() => {
    let alive = true;
    (async () => {
      while (alive) {
        const next = await conn.diagnostics().catch(() => [] as DiagnosticValue[]);
        if (!alive) return;
        if (next.length) {
          const time = clock();
          const before = new Map(rows.map((r) => [r.source, r.value]));
          for (const r of next) {
            if (!(r.source in baseline)) baseline[r.source] = r.value;
            const was = before.get(r.source);
            // A quiet value (a countdown, a voltage) is logged only when it jumps up: a countdown the
            // device restarted, a charger plugged in. Small wobbles are not.
            const logged = r.quiet
              ? was != null && r.value != null && r.value - was > Math.max(5, Math.abs(was) * 0.1)
              : was !== r.value;
            if (before.has(r.source) && logged) {
              log = [{ time, label: r.label, source: r.source, from: was ?? null, to: r.value, temps: temps(), unit: r.unit, scale: r.scale }, ...log].slice(0, 200);
            }
          }
          rows = next;
        }
        await new Promise((r) => setTimeout(r, 1000));
      }
    })();
    return () => {
      alive = false;
    };
  });

  function mark() {
    tap();
    // Every register's value at that moment, so a bit that did not change is in the log too.
    const regs = rows.map((r) => `${r.source}=${show(r.value, r.unit, r.scale)}`).join(' ');
    log = [{ time: clock(), label: 'Marked', source: '', from: null, to: null, temps: temps(), mark: true, regs }, ...log].slice(0, 200);
  }

  function rebase() {
    tap();
    baseline = Object.fromEntries(rows.map((r) => [r.source, r.value]));
  }

  function report() {
    const d = conn.device;
    return [
      `Glow ${__APP_VERSION__} · ${d?.model ?? ''} firmware ${d?.firmware ?? '–'} BLE ${d?.firmwareBle ?? '–'}`,
      `Battery ${d?.battery ?? '–'} %`,
      '',
      ...rows.map((r) => `${r.label} ${r.source}: ${show(r.value, r.unit, r.scale)} (baseline ${show(baseline[r.source] ?? null, r.unit, r.scale)})`),
      '',
      'Changes, newest first:',
      ...(log.length
        ? log.map((c) =>
            c.mark
              ? `${c.time} MARKED at ${c.temps}; ${c.regs}`
              : `${c.time} ${c.label} ${c.source}: ${show(c.from, c.unit, c.scale)} → ${show(c.to, c.unit, c.scale)} ${c.unit ? '' : flips(c.from, c.to)} at ${c.temps}`,
          )
        : ['none']),
      ...(journal.length ? ['', 'Background recording, newest first:', ...journal.map((e) => `${stamp(e.t)} ${e.text}`)] : []),
    ].join('\n');
  }

  async function copy() {
    tap();
    const text = report();
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      // Older WebViews: copy through a selected textarea.
      const area = document.createElement('textarea');
      area.value = text;
      document.body.append(area);
      area.select();
      const ok = document.execCommand('copy');
      area.remove();
      if (!ok) return conn.say('Could not copy. Long-press the log to select it.');
    }
    copied = true;
    setTimeout(() => (copied = false), 2000);
  }
</script>

<div class="overlay" transition:fly={{ y: 16, duration: 300 }}>
  <div class="screen">
    <header>
      <button type="button" class="round press" aria-label="Back to Settings" onclick={onclose}>
        <Icon name="back" size={20} color="var(--navy)" />
      </button>
      <h1>Diagnostics</h1>
    </header>

    <p class="intro">
      Raw registers, read over and over; one pass can take several seconds. Bits that differ from the baseline are
      orange, and every change is logged with the temperature. Tap Mark now the moment you see something on the
      device, such as the LED turning green, then copy the log.
    </p>

    <section class="card regs">
      <div class="reg head num" aria-hidden="true">
        <span></span>
        <span class="cells">{#each bits as i (i)}<span>{i % 4 === 0 || i === 15 ? i : ''}</span>{/each}</span>
      </div>
      {#each rows as r (r.source)}
        <div class="reg">
          <div class="r-top">
            <span class="r-label">{r.label}</span>
            <span class="r-src num">{r.source}</span>
            <span class="r-hex num">{show(r.value, r.unit, r.scale)}</span>
          </div>
          {#if !r.unit}
            <span class="cells num">
              {#each bits as i (i)}<span class:hi={changed(r.source, r.value, i)} class:one={bit(r.value, i) === '1'}>{bit(r.value, i)}</span>{/each}
            </span>
          {/if}
        </div>
      {:else}
        <div class="waiting"><span class="spinner"></span>Reading the device…</div>
      {/each}
    </section>

    <button type="button" class="primary press markbtn" onclick={mark}>Mark now</button>
    <div class="actions">
      <button type="button" class="secondary press" onclick={rebase}>Mark as baseline</button>
      <button type="button" class="primary press" onclick={copy}>{copied ? 'Copied' : 'Copy log'}</button>
    </div>

    <section class="group">
      <h2>Changes</h2>
      <div class="card log num">
        {#each log as c (c)}
          <div class="change" class:mark={c.mark}>
            <span class="c-time">{c.time}</span>
            {#if c.mark}
              <span class="c-what">Marked</span>
            {:else}
              <span class="c-what">{c.label} {show(c.from, c.unit, c.scale)} → {show(c.to, c.unit, c.scale)}</span>
              {#if !c.unit}<span class="c-bits">{flips(c.from, c.to)}</span>{/if}
            {/if}
            <span class="c-temps">{c.temps}</span>
          </div>
        {:else}
          <div class="none">No changes yet.</div>
        {/each}
      </div>
    </section>

    {#if journal.length}
      <section class="group">
        <h2>Background recording</h2>
        <div class="card log num">
          {#each journal.slice(0, 300) as e, i (i)}
            <div class="change event" class:mark={trouble(e.text)}>
              <span class="c-time">{stamp(e.t)}</span>
              <span class="c-what">{e.text}</span>
            </div>
          {/each}
        </div>
      </section>
    {/if}
  </div>
</div>

<style>
  .overlay {
    position: fixed;
    inset: 0;
    z-index: 30;
    overflow-y: auto;
    background: var(--bg);
  }
  .screen {
    padding-bottom: calc(var(--sab) + 24px);
  }
  header {
    display: flex;
    align-items: center;
    gap: 12px;
    height: 44px;
  }
  h1 {
    margin: 0;
    font-size: 26px;
    font-weight: 800;
    color: var(--navy);
  }
  .intro {
    margin: 0;
    font-size: 14px;
    line-height: 1.4;
    color: var(--muted-2);
  }
  .regs {
    padding: 8px 16px;
  }
  .reg {
    padding: 10px 0;
    border-bottom: 1px solid var(--divider);
    display: flex;
    flex-direction: column;
    gap: 6px;
  }
  .reg:last-child {
    border-bottom: 0;
  }
  .reg.head {
    padding: 4px 0 0;
    border-bottom: 0;
    font-size: 10px;
    color: var(--muted);
  }
  .r-top {
    display: flex;
    align-items: baseline;
    gap: 8px;
  }
  .r-label {
    flex-grow: 1;
    font-size: 14px;
    font-weight: 700;
    color: var(--navy);
  }
  .r-src {
    font-size: 11px;
    color: var(--muted);
  }
  .r-hex {
    font-size: 14px;
    font-weight: 700;
    color: var(--navy);
    min-width: 58px;
    text-align: right;
  }
  .cells {
    display: grid;
    grid-template-columns: repeat(16, minmax(0, 1fr));
    gap: 2px;
    text-align: center;
  }
  .reg:not(.head) .cells span {
    font-size: 12px;
    line-height: 20px;
    border-radius: 5px;
    background: var(--card-2);
    color: var(--faint);
  }
  .reg:not(.head) .cells span.one {
    color: var(--navy);
    font-weight: 700;
  }
  .reg:not(.head) .cells span.hi {
    background: var(--orange);
    color: var(--navy-deep);
    font-weight: 800;
  }
  .waiting {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 48px;
    font-size: 14px;
    color: var(--muted);
  }
  .actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .actions button {
    height: 52px;
    font-size: 15px;
  }
  h2 {
    margin: 8px 4px 8px;
    font-size: 12px;
    font-weight: 800;
    letter-spacing: 0.18em;
    text-transform: uppercase;
    color: var(--muted-2);
  }
  .log {
    padding: 6px 16px;
    user-select: text;
    -webkit-user-select: text;
  }
  .change {
    padding: 8px 0;
    border-bottom: 1px solid var(--divider);
    display: grid;
    grid-template-columns: auto 1fr;
    column-gap: 10px;
    font-size: 13px;
    color: var(--navy);
  }
  .change:last-child {
    border-bottom: 0;
  }
  .c-time {
    color: var(--muted);
  }
  .c-what {
    font-weight: 700;
  }
  .c-temps {
    grid-column: 2;
    font-size: 12px;
    color: var(--muted);
  }
  .change.mark .c-what {
    color: var(--orange-ink);
  }
  /* The recorder's journal: many lines, most of them routine, so only the marked ones stand out. */
  .change.event {
    grid-template-columns: 1fr;
  }
  .change.event:not(.mark) .c-what {
    font-weight: 500;
  }
  .markbtn {
    height: 52px;
    font-size: 15px;
  }
  .c-bits {
    grid-column: 2;
    color: var(--orange-ink);
    font-weight: 600;
  }
  .none {
    padding: 12px 0;
    font-size: 14px;
    color: var(--muted);
  }
</style>
