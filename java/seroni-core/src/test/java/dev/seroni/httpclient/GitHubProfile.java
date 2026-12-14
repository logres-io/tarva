package dev.seroni.httpclient;

import dev.seroni.ValueBased;

@ValueBased
record GitHubProfile(String login, String name) {}
