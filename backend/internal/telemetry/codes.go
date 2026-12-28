package telemetry

// codeNames gives the meaning of signals whose value is a code of SAE J1979 instead of a quantity.
// The names are the ones of the app CSV and of the diagnostics snapshot.
var codeNames = map[string]map[float64]string{
	"fuel_system": {
		0: "engine_off", 1: "open_loop_cold", 2: "closed_loop", 4: "open_loop_load", 8: "open_loop_fault", 16: "closed_loop_fault",
	},
	"fuel_type": {
		1: "gasoline", 2: "methanol", 3: "ethanol", 4: "diesel", 5: "lpg", 6: "cng", 7: "propane", 8: "electric",
		9: "bifuel_gasoline", 11: "bifuel_ethanol", 13: "bifuel_cng", 17: "hybrid_gasoline", 18: "hybrid_ethanol", 19: "hybrid_diesel",
	},
}

// CodeName returns the name of a coded value, or false for quantities and unknown codes.
func CodeName(signal string, value float64) (string, bool) {
	name, ok := codeNames[signal][value]
	return name, ok
}
