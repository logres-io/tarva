package dev.tarva.httpclient;

import dev.tarva.ValueBased;

@ValueBased
record GitHubProfile(String login, String name) {}
