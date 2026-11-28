package com.eventdrop.api;

import com.eventdrop.http.Router;
import com.eventdrop.services.UserService;

import static com.eventdrop.http.Router.Access.*;

public final class AuthAPI {
    private AuthAPI() {}

    public static void register(Router r) {
        r.post("/v1/auth/login", PUBLIC, ctx -> ctx.respond(UserService.login(ctx.body(), ctx.ip())));
        r.get("/v1/auth/me", USER, ctx -> ctx.respond(UserService.me(ctx.principal())));
        r.post("/v1/auth/change-password", USER, ctx -> ctx.respond(UserService.changePassword(ctx.principal(), ctx.body())));
    }
}
