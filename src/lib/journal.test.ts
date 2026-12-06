import { describe, expect, it } from 'vitest';
import { parseJournal } from './journal';

describe('background journal', () => {
  it('reads the events newest first, an earlier end written late in its place', () => {
    const text = [
      '1000 Android: device appeared',
      '2000 starting the recorder',
      '9000 Glow\'s process started (4321)',
      "5000 Android: Glow's process ended (1234): killed (signal 9), it was idle (cached)",
      '9000 Android: device appeared',
      '',
    ].join('\n');
    expect(parseJournal(text).map((e) => `${e.t} ${e.text.split(' ').slice(0, 3).join(' ')}`)).toEqual([
      '9000 Android: device appeared',
      "9000 Glow's process started",
      "5000 Android: Glow's process",
      '2000 starting the recorder',
      '1000 Android: device appeared',
    ]);
  });

  it('skips what is not an event: a line cut short, no text, no time', () => {
    expect(parseJournal('garbage\n1000\n1000 \n abc\n2000 ok\n17')).toEqual([{ t: 2000, text: 'ok' }]);
    expect(parseJournal('')).toEqual([]);
  });
});
