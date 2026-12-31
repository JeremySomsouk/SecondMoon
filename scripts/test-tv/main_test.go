package main

import (
	"strings"
	"testing"
)

func TestParseForeground(t *testing.T) {
	sample := `
  mCurrentFocus=Window{abc123 u0 app.secondmoon.tv/app.secondmoon.tv.MainActivity}
  mFocusedApp=ActivityRecord{xyz u0 app.secondmoon.tv/.MainActivity}
`
	if got := parseForeground(sample); got != "app.secondmoon.tv" {
		t.Fatalf("got %q, want %q", got, "app.secondmoon.tv")
	}
	if got := parseForeground("  mCurrentFocus=null\n"); got != "" {
		t.Fatalf("got %q, want empty string", got)
	}
}

func TestParseFocused(t *testing.T) {
	doc := []byte(`<?xml version='1.0' encoding='UTF-8' standalone='yes'?>
<hierarchy rotation="0">
  <node index="0" focused="false" content-desc="Other">
    <node index="1" focused="true" content-desc="000 Test 1" />
  </node>
</hierarchy>`)
	got, err := parseFocused(doc)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got != "000 Test 1" {
		t.Fatalf("got %q, want %q", got, "000 Test 1")
	}

	none, err := parseFocused([]byte(`<hierarchy><node focused="false" content-desc="No" /></hierarchy>`))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if none != "" {
		t.Fatalf("got %q, want empty string", none)
	}
}

func TestFixtureManifest(t *testing.T) {
	got := fixtureManifest("app.secondmoon.fixture.one", "000 Test 0")
	for _, want := range []string{
		`package="app.secondmoon.fixture.one"`,
		`android:label="000 Test 0"`,
		`android.intent.category.LEANBACK_LAUNCHER`,
	} {
		if !strings.Contains(got, want) {
			t.Fatalf("fixture manifest missing %q:\n%s", want, got)
		}
	}
}
