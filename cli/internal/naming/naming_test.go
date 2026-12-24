package naming

import "testing"

func TestNames(t *testing.T) {
	for in, want := range map[string]string{
		"Post": "posts", "BlogCategory": "blog_categories", "HTTPLog": "http_logs", "SalesPerson": "sales_people",
		"Status": "statuses", "Day": "days", "UserData": "user_data", "Box": "boxes",
	} {
		if got := Plural(Snake(in)); got != want {
			t.Errorf("%s: %s, not %s", in, got, want)
		}
	}
}

func TestCases(t *testing.T) {
	for in, want := range map[string][2]string{
		"BlogPost": {"blog-post", "blogPost"}, "blog_post": {"blog-post", "blogPost"}, "HTTPLog": {"http-log", "hTTPLog"}, "x": {"x", "x"},
	} {
		if got := [2]string{Kebab(in), Camel(in)}; got != want {
			t.Errorf("%s: %v, not %v", in, got, want)
		}
	}
}
