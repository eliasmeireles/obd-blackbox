import { t, locale } from './i18n.js';
const range = (from, to, name) => id => id >= from && id <= to ? name(id - from) : null;
const bank = key => index => t('test_result_bank', { name: t(`test_result_${key}`), n: index + 1 });
const sensor = key => index => t(`test_result_${key}`, { n: index % 4 + 1, b: Math.floor(index / 4) + 1 });
// Monitors (MID) of SAE J1979; any other one is shown by its code.
const MONITORS = [
  range(0x01, 0x10, sensor('sensor')), range(0x21, 0x24, bank('catalyst')), range(0x31, 0x34, bank('egr')), range(0x35, 0x38, bank('vvt')),
  range(0x39, 0x3C, index => t('test_result_evap', { n: number([3.8, 2.3, 1, 0.5][index]) })), range(0x3D, 0x3D, () => t('test_result_purge')),
  range(0x41, 0x50, sensor('heater')), range(0x61, 0x64, bank('heated_catalyst')), range(0x71, 0x74, index => t('test_result_air', { n: index + 1 })),
  range(0x81, 0x84, bank('fuel')), range(0x85, 0x86, bank('boost')), range(0x90, 0x91, bank('nox_absorber')), range(0x98, 0x99, bank('nox_catalyst')),
  range(0xA1, 0xA1, () => t('test_result_misfire')), range(0xA2, 0xAD, index => t('test_result_misfire_cylinder', { n: index + 1 })), range(0xB0, 0xB1, bank('particulate'))
];
function number(value) { return new Intl.NumberFormat(locale(), { maximumSignificantDigits: 5 }).format(value); }
function testName(monitor, test) {
  const id = parseInt(monitor, 16), code = parseInt(test, 16);
  const name = MONITORS.map(find => find(id)).find(Boolean) || t('test_result_unknown', { id: String(monitor) });
  return `${name} · ${t(code >= 0x01 && code <= 0x0C ? `test_result_t${code.toString(16).padStart(2, '0')}` : 'test_result_test', { id: String(test) })}`;
}
const known = value => Number.isFinite(value) ? value : null;
/** Table cells and state (`passed`, `failed` or `pending`) of one `[monitor, test, value, min, max, unit]`. */
export function testResultRow([monitor, test, rawValue, rawMin, rawMax, unit]) {
  const name = testName(monitor, test), value = known(rawValue), min = known(rawMin), max = known(rawMax);
  if (value === null) return { state: 'pending', cells: [name, '—', '—', '—', t('test_result_pending')] };
  const suffix = unit ? ` ${unit}` : typeof unit === 'string' ? '' : ` (${t('test_result_raw')})`;
  const limits = min !== null && max !== null ? t('test_result_range', { a: number(min), b: number(max) + suffix })
    : max !== null ? t('test_result_up_to', { v: number(max) + suffix }) : min !== null ? t('test_result_from', { v: number(min) + suffix }) : t('test_result_no_limit');
  let margin = Infinity;
  if (min !== null) margin = value - min;
  if (max !== null) margin = Math.min(margin, max - value);
  const state = margin >= 0 ? 'passed' : 'failed', limit = min === null ? max : max === null ? min : null;
  let distance = '—';
  if (Number.isFinite(margin)) {
    distance = number(Math.abs(margin)) + (unit ? suffix : '');
    if (limit) distance += ` (${number(Math.round(Math.abs(margin / limit) * 100))}%)`;
    if (margin < 0) distance = t('test_result_beyond', { v: distance });
  }
  return { state, cells: [name, number(value) + suffix, limits, distance, t(`test_result_${state}`)] };
}
