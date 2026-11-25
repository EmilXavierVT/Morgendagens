package app.services.calendar;

import app.entities.CalendarFeed;
import app.entities.CalendarSubscription;
import app.entities.User;
import app.exceptions.ApiException;
import app.utils.Utils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

public class CalendarSubscriptionService {
    private static final Pattern TOKEN = Pattern.compile("([a-f0-9-]{36})\\.([A-Za-z0-9_-]{43})");

    private final EntityManagerFactory emf;

    public CalendarSubscriptionService(EntityManagerFactory emf) {
        this.emf = emf;
    }

    public String getOrCreateToken(String email, CalendarFeed feed) {
        return emf.callInTransaction(em -> {
            User owner = lockOwner(em, email, feed);
            CalendarSubscription subscription = findSubscription(em, owner, feed);
            if (subscription == null) {
                subscription = new CalendarSubscription(owner, feed);
                em.persist(subscription);
            }
            UUID id = subscription.getId();
            return id + "." + signature(id);
        });
    }

    public void revoke(String email, CalendarFeed feed) {
        emf.runInTransaction(em -> {
            User owner = lockOwner(em, email, feed);
            CalendarSubscription subscription = findSubscription(em, owner, feed);
            if (subscription != null) em.remove(subscription);
        });
    }

    public CalendarSubscription resolve(String token) {
        var match = TOKEN.matcher(token);
        if (!match.matches()) throw new ApiException(404, "Calendar link not found");

        UUID id;
        try {
            id = UUID.fromString(match.group(1));
        } catch (IllegalArgumentException e) {
            throw new ApiException(404, "Calendar link not found");
        }
        if (!MessageDigest.isEqual(signature(id).getBytes(StandardCharsets.US_ASCII),
                match.group(2).getBytes(StandardCharsets.US_ASCII))) {
            throw new ApiException(404, "Calendar link not found");
        }

        try (EntityManager em = emf.createEntityManager()) {
            CalendarSubscription subscription = em.find(CalendarSubscription.class, id);
            if (subscription == null || !subscription.getFeed().isAllowedFor(subscription.getOwner())) {
                throw new ApiException(404, "Calendar link not found");
            }
            return subscription;
        }
    }

    private User lockOwner(EntityManager em, String email, CalendarFeed feed) {
        // Serialize link creation and revocation for this account, including before a link exists.
        User owner = em.createQuery("SELECT u FROM User u WHERE u.email = :email", User.class)
                .setParameter("email", email)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getSingleResultOrNull();
        if (owner == null) throw new ApiException(401, "Authenticated user no longer exists");
        if (!feed.isAllowedFor(owner)) throw new ApiException(403, "Calendar access is required");
        return owner;
    }

    private CalendarSubscription findSubscription(EntityManager em, User owner, CalendarFeed feed) {
        return em.createQuery("""
                SELECT s FROM CalendarSubscription s WHERE s.owner = :owner AND s.feed = :feed
                """, CalendarSubscription.class)
                .setParameter("owner", owner)
                .setParameter("feed", feed)
                .getSingleResultOrNull();
    }

    private static String signature(UUID id) {
        byte[] key = Utils.getApplicationProperty("SECRET_KEY").getBytes(StandardCharsets.UTF_8);
        // Give calendar signatures a separate message format from app login tokens.
        byte[] message = ("morgendagens-calendar:" + id).getBytes(StandardCharsets.US_ASCII);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign calendar link", e);
        }
    }
}
