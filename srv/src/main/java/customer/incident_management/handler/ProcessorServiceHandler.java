package customer.incident_management.handler;

import cds.gen.api_business_partner.ApiBusinessPartner;
import cds.gen.remoteservice.BusinessPartner;
import com.sap.cds.Result;
import com.sap.cds.ql.Select;
import com.sap.cds.ql.Upsert;
import com.sap.cds.ql.cqn.CqnSelect;
import com.sap.cds.services.cds.CdsReadEventContext;
import com.sap.cds.services.cds.CqnService;
import com.sap.cds.services.handler.annotations.After;
import com.sap.cds.services.handler.annotations.On;
import org.springframework.beans.factory.annotation.Autowired;
import static cds.gen.remoteservice.RemoteService_.BUSINESS_PARTNER;
import cds.gen.processorservice.Incidents;
import cds.gen.processorservice.ProcessorService_;
import cds.gen.sap.capire.incidents.*;
import com.sap.cds.ql.Select;
import com.sap.cds.services.ErrorStatuses;
import com.sap.cds.services.ServiceException;
import com.sap.cds.services.cds.CqnService;
import com.sap.cds.services.handler.EventHandler;
import com.sap.cds.services.handler.annotations.Before;
import com.sap.cds.services.handler.annotations.ServiceName;
import com.sap.cds.services.persistence.PersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Locale;

@Component
@ServiceName(ProcessorService_.CDS_NAME)  
public class ProcessorServiceHandler implements EventHandler {

	@Autowired
	private PersistenceService db;
	ApiBusinessPartner bupa;
/*
 * Change the urgency of an incident to "high" if the title contains the word "urgent"
 */
	private static final Logger logger = LoggerFactory.getLogger(ProcessorServiceHandler.class);
	@Before(event = CqnService.EVENT_CREATE)  
	public void ensureHighUrgencyForIncidentsWithUrgentInTitle(List<Incidents> incidents) {  
		for (Incidents incident : incidents) {
			if (incident.getTitle().toLowerCase(Locale.ENGLISH).contains("urgent") &&
            (incident.getUrgencyCode() == null || !incident.getUrgencyCode().equals("H"))) {  
                incident.setUrgencyCode("H");  
				logger.info("Adjusted Urgency for incident '{}' to 'HIGH'.", incident.getTitle());  
			}  

		}  
	}
/*
 * Handler to avoid updating a "closed" incident
 */
    @Before(event = CqnService.EVENT_UPDATE)  
	public void onUpdate(Incidents incident) { 
        Incidents in = db.run(Select.from((Class<Incidents_>) Incidents_.class).where(i -> i.ID().eq(incident.getId()))).single(Incidents.class);
		if(in.getStatusCode().equals("C")){
            throw new ServiceException(ErrorStatuses.CONFLICT, "Can't modify a closed incident");
        }

	}

@On(entity = Customers_.CDS_NAME)
public Result onCustomerRead(CdsReadEventContext context) {
 long top = context.getCqn().top();
 long skip = context.getCqn().skip();
 CqnSelect select = Select.from(BUSINESS_PARTNER)
     .columns(
         bp -> bp._all(),
         bp -> bp.addresses().expand(a -> a.email().expand(em -> em.email()))
     )
     .inlineCount()
     .limit(top, skip);
 Result result = bupa.run(select);
 result.streamOf(BusinessPartner.class).forEach(businessPartner -> {
     businessPartner.put(Customers.EMAIL, businessPartner.getAddresses().stream()
         .findFirst()
         .flatMap(address -> address.getEmail().stream().findFirst())
         .map(e -> e.getEmail())
         .orElse(null));
 });

 return result;
}

@After(event = CqnService.EVENT_CREATE)
public void customerCache(Incidents incident) {
String customerId = incident.getCustomerId();

 CqnSelect select = Select.from(BUSINESS_PARTNER)
     .columns(
         bp -> bp._all(),
         bp -> bp.addresses().expand(a -> a.email().expand(em -> em.email()))
     )
     .where(i -> i.ID().eq(customerId));

 BusinessPartner businessPartner = bupa.run(select).single(BusinessPartner.class);

 if (businessPartner.getAddresses() != null) {
     businessPartner.put(
         cds.gen.processorservice.Customers.EMAIL,
         businessPartner.getAddresses().stream()
             .findFirst()// Get the first address
             .flatMap(address -> {
                 if (address.getEmail() != null) {
                     return address.getEmail().stream().findFirst();// Get the first email if the list is not
                 } else {
                     return null;
                 }
             })
             .map(e -> e.getEmail())// Map to the email string
             .orElse(null)
     );
 } else {
     businessPartner.put(Customers.EMAIL, null);
 }

 businessPartner.remove(BusinessPartner.ADDRESSES);
 db.run(Upsert.into(Customers_.CDS_NAME).entry(businessPartner));
 logger.debug("Cached the business partner in local database");
}

}
