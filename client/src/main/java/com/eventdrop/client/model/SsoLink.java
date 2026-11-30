package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One-time dashboard sign-in for a host. Redirect the user's browser to {@link #loginUrl()}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SsoLink(String token, @JsonProperty("expires_in") long expiresIn, @JsonProperty("login_url") String loginUrl) {}
