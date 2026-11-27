package app.config;

import app.entities.*;
import org.hibernate.cfg.Configuration;

final class EntityRegistry {

    private EntityRegistry() {}

    static void registerEntities(Configuration configuration) {
        configuration.addAnnotatedClass(User.class);
        configuration.addAnnotatedClass(Product.class);
        configuration.addAnnotatedClass(EconomicCustomer.class);
        configuration.addAnnotatedClass(Tenant.class);
        configuration.addAnnotatedClass(Request.class);
        configuration.addAnnotatedClass(ProductInRequest.class);
        configuration.addAnnotatedClass(Message.class);
        configuration.addAnnotatedClass(Role.class);
        configuration.addAnnotatedClass(WorkLog.class);
        configuration.addAnnotatedClass(CalendarSubscription.class);
        configuration.addAnnotatedClass(CleaningAppointment.class);
        configuration.addAnnotatedClass(CleaningProject.class);
        configuration.addAnnotatedClass(CleaningList.class);
        configuration.addAnnotatedClass(CleaningVisitChecklist.class);
        configuration.addAnnotatedClass(CleaningVisitTask.class);
        configuration.addAnnotatedClass(CleaningAssignmentTask.class);
        configuration.addAnnotatedClass(CleaningInvoiceRecord.class);
        configuration.addAnnotatedClass(SubscriptionDeal.class);
        configuration.addAnnotatedClass(YouthIslandBooking.class);
        configuration.addAnnotatedClass(YouthIslandBookingItem.class);
        configuration.addAnnotatedClass(YouthIslandBookingEdit.class);
        configuration.addAnnotatedClass(YouthIslandInvoiceRecord.class);
    }
}
