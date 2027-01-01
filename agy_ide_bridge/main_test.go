package main

import (
	"net/url"
	"testing"
)

func TestEarlyDispatch(t *testing.T) {
	for _, tc := range []struct {
		args []string
		want string
	}{
		{[]string{"relocate-debs", "--native-host", "--link-only"}, "relocate-debs"},
		{[]string{"termux-mirrors", "list"}, "termux-mirrors"},
		{[]string{"--native-host", "--socket", "test"}, "native-host"},
		{[]string{"chrome-extension://example/", "--parent-window=33"}, "native-host"},
		{[]string{"--headless", "--native-host"}, "native-host"},
		{[]string{"--link-only"}, ""},
		{[]string{"--unpatch"}, ""},
	} {
		if got := earlyMode(tc.args); got != tc.want {
			t.Errorf("got %q, want %q", got, tc.want)
		}
	}
}

func TestQueryNamesKeepsValuesOutOfTheLog(t *testing.T) {
	got := queryNames(url.Values{"token": {"secret"}, "path": {"/private"}})
	if got != "path, token" {
		t.Errorf("got %q", got)
	}
}
