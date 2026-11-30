package com.eventdrop.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Create or update a host. On update only the fields you set are changed.
 * <pre>{@code
 * HostRequest.builder()
 *     .fullName("Amina Otieno").email("amina@example.com")
 *     .externalRef("org-42").planCode("PRO")
 *     .validUntil(Instant.parse("2027-01-31T23:59:00Z"))
 *     .build();
 * }</pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class HostRequest {
    @JsonProperty("full_name") String fullName;
    @JsonProperty("email") String email;
    @JsonProperty("phone_no") String phone;
    @JsonProperty("password") String password;
    @JsonProperty("external_ref") String externalRef;
    @JsonProperty("plan_code") String planCode;
    @JsonProperty("status") String status;
    @JsonProperty("account_valid_from") Instant validFrom;
    @JsonProperty("account_valid_until") Instant validUntil;

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final HostRequest r = new HostRequest();
        public Builder fullName(String v) { r.fullName = v; return this; }
        public Builder email(String v) { r.email = v; return this; }
        /** Any format: 0712345678, +254712345678 ... */
        public Builder phone(String v) { r.phone = v; return this; }
        /** Optional. Hosts created by a platform usually sign in through {@code hosts().ssoLink(...)} instead. */
        public Builder password(String v) { r.password = v; return this; }
        /** Your own id for this organiser; unique per platform. */
        public Builder externalRef(String v) { r.externalRef = v; return this; }
        /** FREE, PRO, UNLIMITED or a plan your admin created. */
        public Builder planCode(String v) { r.planCode = v; return this; }
        /** ACTIVE, INACTIVE or SUSPENDED. */
        public Builder status(String v) { r.status = v; return this; }
        public Builder validFrom(Instant v) { r.validFrom = v; return this; }
        /** After this moment the host can't log in and their events stop accepting uploads. */
        public Builder validUntil(Instant v) { r.validUntil = v; return this; }
        public HostRequest build() { return r; }
    }
}
