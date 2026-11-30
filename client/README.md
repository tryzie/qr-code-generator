# eventdrop-client

Java 17+ client for the EventDrop API. Drop it into an events platform (or any Java project) to create organisers and
events, get QR codes and posters, read and moderate uploads, sign organisers into their dashboard, and verify webhooks.
Its only dependency is Jackson.

## Install

```bash
cd client && mvn install
```

```xml
<dependency>
    <groupId>com.eventdrop</groupId>
    <artifactId>eventdrop-client</artifactId>
    <version>1.0.0</version>
</dependency>
```

Get an API key and webhook signing secret from the EventDrop admin console: **Integrations → Add platform → Create key**.

## Use

```java
EventDropClient eventDrop = EventDropClient.builder()
        .baseUrl("https://photos.example.com")
        .apiKey(System.getenv("EVENTDROP_API_KEY"))
        .build();                                   // thread-safe: create once, reuse

// an organiser on your platform -> an EventDrop host, valid for 30 days
Host host = eventDrop.hosts().create(HostRequest.builder()
        .fullName("Amina Otieno").email("amina@example.com")
        .externalRef("org-42")                      // your id; find it later with hosts().findByExternalRef
        .planCode("PRO")
        .validUntil(Instant.now().plus(30, ChronoUnit.DAYS))
        .build());

// one of their events
Event event = eventDrop.events().create(EventRequest.builder()
        .hostId(host.id())
        .externalRef("evt-9001")
        .title("Nairobi Tech Gala")
        .startsAt(Instant.parse("2026-12-12T16:00:00Z"))
        .settings(EventSettings.builder()
                .identifyGuests("SMS_OTP", "NAME", "PHONE")   // or .anonymousGuests()
                .moderationMode("MANUAL")
                .galleryVisibility("GUESTS")
                .maxFilesPerGuest(30)
                .slideshow(8, true, true)
                .build())
        .build());

String uploadPage = event.guestUrl();               // what the QR code opens
String venueScreen = event.links().slideshowUrl();  // open on the TV at the venue
byte[] qr = eventDrop.events().qrPng(event.id(), 800);
byte[] cards = eventDrop.events().posterPdf(event.id(), "cards");

// send the organiser straight to their dashboard (no password needed)
SsoLink link = eventDrop.hosts().ssoLink(host.id(), Duration.ofMinutes(15), "/events/" + event.id() + "/media");
response.sendRedirect(link.loginUrl());

// uploads
Page<Media> pending = eventDrop.media().list(event.id(), MediaQuery.all().moderationStatus("PENDING"));
eventDrop.media().approve(event.id(), pending.items().get(0).mediaUid());
List<Media> newSince = eventDrop.media().listAll(event.id(), MediaQuery.all().since(lastSync));
String zip = eventDrop.media().zipDownloadUrl(event.id(), "APPROVED");   // valid 1 hour

// lifecycle
eventDrop.events().close(event.id());
eventDrop.hosts().setAccessUntil(host.id(), Instant.now().plus(7, ChronoUnit.DAYS));
eventDrop.events().updateSettings(event.id(), EventSettings.builder().noLimit("max_files_per_guest").build());
```

Errors throw `EventDropException` with `status()`, `code()` (e.g. `LIMIT_REACHED`, `ACCOUNT_EXPIRED`) and helpers
`isNotFound()`, `isLimitReached()`, `isRetryable()`. GET and PUT calls are retried automatically on connection errors,
429 and 5xx (2 retries by default); POST and DELETE are not.

## Webhooks

```java
WebhookVerifier verifier = new WebhookVerifier(System.getenv("EVENTDROP_WEBHOOK_SECRET"));

// Servlet / Spring / Undertow: read the raw body bytes, don't let a framework re-serialise them
WebhookEvent event = verifier.verify(request.getHeader(WebhookVerifier.SIGNATURE_HEADER), rawBodyBytes);

switch (event.type()) {
    case WebhookEvent.MEDIA_UPLOADED -> notifyOrganiser(event.hostExternalRef(), event.data().path("media"));
    case WebhookEvent.MEDIA_TAGGED -> index(event.data().path("media_uid").asText(), event.data().path("tags"));
    default -> { }
}
// respond 2xx quickly; deliveries are retried with back-off otherwise. event.id() is unique per delivery.
```

`verify` throws `WebhookVerificationException` for a missing, wrong or older-than-5-minutes signature.

## Tests

```bash
mvn test
```

Unit tests run against a stub server. To also run the live test against a real server:

```bash
EVENTDROP_IT_URL=http://localhost:9010 EVENTDROP_IT_API_KEY=edk_... EVENTDROP_IT_WEBHOOK_SECRET=whsec_... mvn test
```

(point that platform's webhook URL at `http://127.0.0.1:18765/hook` so the test can receive and verify a webhook).
