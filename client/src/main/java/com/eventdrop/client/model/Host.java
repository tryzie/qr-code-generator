package com.eventdrop.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/** A host (event organiser) account. {@code accountState} is ACTIVE, EXPIRED, NOT_YET_VALID, INACTIVE or SUSPENDED. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Host(
        long id,
        @JsonProperty("external_ref") String externalRef,
        @JsonProperty("full_name") String fullName,
        String email,
        @JsonProperty("phone_no") Long phoneNo,
        String role,
        String status,
        @JsonProperty("plan_code") String planCode,
        @JsonProperty("account_valid_from") Instant accountValidFrom,
        @JsonProperty("account_valid_until") Instant accountValidUntil,
        @JsonProperty("account_state") String accountState,
        @JsonProperty("date_created") Instant dateCreated) {

    public boolean isUsable() { return "ACTIVE".equals(accountState); }
}
