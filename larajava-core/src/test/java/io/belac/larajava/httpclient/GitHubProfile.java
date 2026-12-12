package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;

@ValueBased
record GitHubProfile(String login, String name) {}
