package app.services.routeSecurity.routes;

import app.dto.CleaningListDTO;
import app.dto.CleaningVisitChecklistDTO;
import app.services.cleaning.CleaningListService;
import app.services.cleaning.CleaningVisitChecklistService;
import io.javalin.http.Context;
import jakarta.persistence.EntityManagerFactory;

public class CleaningListRoutes {
    private final CleaningListService service;
    private final CleaningVisitChecklistService checklists;

    public CleaningListRoutes(EntityManagerFactory emf) {
        service = new CleaningListService(emf);
        checklists = new CleaningVisitChecklistService(emf);
    }

    public void customers(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(service.getCustomers(ctx.attribute("user")));
    }

    public void templates(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(service.getTemplates(ctx.attribute("user")));
    }

    public void get(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(service.get(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(), ctx.attribute("user")));
    }

    public void save(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(service.save(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(),
                ctx.bodyAsClass(CleaningListDTO.class), ctx.attribute("user")));
    }

    public void visits(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(checklists.visits(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(), ctx.attribute("user")));
    }

    public void checklist(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(checklists.get(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(),
                ctx.pathParamAsClass("visitId", Long.class).get(), ctx.attribute("user")));
    }

    public void start(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(checklists.start(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(),
                ctx.pathParamAsClass("visitId", Long.class).get(), ctx.attribute("user")));
    }

    public void complete(Context ctx) {
        ctx.header("Cache-Control", "private, no-store");
        ctx.json(checklists.complete(ctx.pathParam("type"), ctx.pathParamAsClass("id", Long.class).get(),
                ctx.pathParamAsClass("visitId", Long.class).get(), ctx.pathParamAsClass("taskId", Long.class).get(),
                ctx.bodyAsClass(CleaningVisitChecklistDTO.Completion.class), ctx.attribute("user")));
    }
}
