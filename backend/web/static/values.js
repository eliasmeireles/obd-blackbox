import { t, hasTranslation } from './i18n.js';
import { number } from './format.js';
export const signal = key => hasTranslation('signal_' + key) ? [t('signal_' + key), t('unit_' + key)] : [key, ''];
// Estimates and coarse readings would suggest a precision they do not have with two decimals.
const DECIMALS = { relative_throttle_pct: 0, throttle_b_pct: 0, pedal_e_pct: 0, abs_load_pct: 0, ethanol_pct: 0, maf_gs: 1, fuel_rate_lph: 1, odometer_km: 1, fuel_liters_est: 1, fuel_range_km_est: 0, fuel_rate_lph_est: 1, timing_deg: 1, cmd_throttle_pct: 0 };
// Signals whose value is a code of SAE J1979, with the text of each code.
const CODES = {
  fuel_system: { 0: 'fuel_off', 1: 'fuel_cold', 2: 'fuel_closed', 4: 'fuel_load', 8: 'fuel_fault', 16: 'fuel_closed_fault' },
  fuel_type: {
    1: 'type_gasoline', 2: 'type_methanol', 3: 'type_ethanol', 4: 'type_diesel', 5: 'type_lpg', 6: 'type_cng', 7: 'type_propane', 8: 'type_electric',
    9: 'type_bifuel_gasoline', 11: 'type_bifuel_ethanol', 13: 'type_bifuel_cng', 17: 'type_hybrid_gasoline', 18: 'type_hybrid_ethanol', 19: 'type_hybrid_diesel'
  }
};
export function valueText(value, key) {
  if (value === null || value === undefined) return t('unavailable');
  if (CODES[key]?.[value]) return t(CODES[key][value]);
  if (typeof value === 'number') return number(value, DECIMALS[key] ?? (Number.isInteger(value) ? 0 : 2));
  if (typeof value === 'boolean') return t(value ? 'yes' : 'no');
  return typeof value === 'object' ? JSON.stringify(value) : String(value);
}
export function measured(key, value) {
  const [, unit] = signal(key);
  return `${valueText(value, key)}${value != null && unit ? ` ${unit}` : ''}`;
}
