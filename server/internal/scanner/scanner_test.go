package scanner

import "testing"

func TestParseProbeDuration(t *testing.T) {
	tests := map[string]int64{
		"234.567000\n": 234567,
		"1":            1000,
		" 0.0006 ":     1,
	}
	for input, expected := range tests {
		actual, err := parseProbeDuration(input)
		if err != nil || actual != expected {
			t.Errorf("parseProbeDuration(%q) = %d, %v; want %d", input, actual, err, expected)
		}
	}
}

func TestParseProbeDurationRejectsInvalidValues(t *testing.T) {
	for _, input := range []string{"", "N/A", "-1", "0", "NaN", "+Inf"} {
		if duration, err := parseProbeDuration(input); err == nil {
			t.Errorf("parseProbeDuration(%q) = %d without error", input, duration)
		}
	}
}
