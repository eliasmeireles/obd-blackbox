package telemetry

import (
	"testing"

	"github.com/stretchr/testify/require"
)

// TestCodeName checks coded signals, unknown codes and quantities.
func TestCodeName(t *testing.T) {
	t.Run("given a known code then its name is returned", func(t *testing.T) {
		name, ok := CodeName("fuel_system", 2)
		require.True(t, ok)
		require.Equal(t, "closed_loop", name)
	})
	t.Run("given an unknown code or a quantity then there is no name", func(t *testing.T) {
		_, ok := CodeName("fuel_type", 99)
		require.False(t, ok)
		_, ok = CodeName("rpm", 2)
		require.False(t, ok)
	})
}
