package app.services.routeSecurity.routes;

import app.dto.UserDTO;
import app.entities.CalendarFeed;
import app.entities.CalendarSubscription;
import app.exceptions.ApiException;
import app.services.calendar.CalendarFeedService;
import app.services.calendar.CalendarSubscriptionService;
import io.javalin.http.Context;
import io.javalin.http.HandlerType;
import jakarta.persistence.EntityManagerFactory;

import java.util.Map;

public class CalendarRoutes {
    private final CalendarSubscriptionService subscriptions;
    private final CalendarFeedService calendars;

    public CalendarRoutes(EntityManagerFactory emf) {
        subscriptions = new CalendarSubscriptionService(emf);
        calendars = new CalendarFeedService(emf);
    }

    public void getOrCreateSubscription(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        String token = subscriptions.getOrCreateToken(userEmail(ctx), requestedFeed(ctx));
        ctx.json(Map.of("path", "/calendar-feeds/" + token + "/calendar.ics"));
    }

    public void revokeSubscription(Context ctx) {
        subscriptions.revoke(userEmail(ctx), requestedFeed(ctx));
        ctx.status(204);
    }

    public void getCalendar(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        CalendarSubscription subscription = subscriptions.resolve(ctx.pathParam("token"));
        ctx.contentType("text/calendar; charset=utf-8");
        if (ctx.method() != HandlerType.HEAD) {
            ctx.result(calendars.render(subscription.getFeed(), subscription.getOwner().getId()));
        }
    }

    private static String userEmail(Context ctx) {
        UserDTO user = ctx.attribute("user");
        if (user == null || user.getEmail() == null) throw new ApiException(401, "Not authenticated");
        return user.getEmail();
    }

    private static CalendarFeed requestedFeed(Context ctx) {
        CalendarFeed feed = CalendarFeed.fromSlug(ctx.pathParam("feed"));
        if (feed == null) throw new ApiException(404, "Calendar not found");
        return feed;
    }
}
