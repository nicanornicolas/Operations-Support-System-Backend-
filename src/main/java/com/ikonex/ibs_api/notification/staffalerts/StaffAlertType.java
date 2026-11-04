package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.security.Roles;

import java.util.Set;

/**
 * The alerts the system sends to the people who run it, and whether a text message is offered
 * as well as the email.
 * <p>
 * Who receives one is decided where it is raised ({@link StaffAlert.Audience}: roles of the
 * company, the station's staff, the agent a ticket is assigned to, the investor who owns a
 * router). {@code roles} here are the role keys (users.role_key) whose alert settings show
 * the switch for it. Email is on unless the person switched it off; a text message only where
 * {@code smsRoles} says so, or the person switched it on.
 * </p>
 */
public enum StaffAlertType {

    ROUTER_DOWN("Router down",
            "A router has not answered for 10 minutes.",
            Set.of(Roles.COMPANY_ADMIN, Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER, Roles.INVESTOR),
            Set.of(Roles.COMPANY_ADMIN)),
    ROUTER_RESTORED("Router back up",
            "A router that was reported down answers again.",
            Set.of(Roles.COMPANY_ADMIN, Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER, Roles.INVESTOR),
            Set.of()),
    ROUTER_DISCOVERED("New router found",
            "Network discovery found a router that is not registered yet.",
            Set.of(Roles.COMPANY_ADMIN), null),
    TICKET_CREATED("New ticket",
            "A support ticket was opened.",
            Set.of(Roles.COMPANY_ADMIN, Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER), Set.of()),
    TICKET_ASSIGNED("Ticket assigned to me",
            "A support ticket was assigned to you.",
            Set.of(Roles.COMPANY_ADMIN, Roles.MANAGEMENT, Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER,
                    Roles.FINANCE_OFFICER), Set.of()),
    TICKET_SLA_BREACHED("Ticket overdue",
            "A ticket passed its response deadline without being resolved.",
            Set.of(Roles.COMPANY_ADMIN, Roles.MANAGEMENT, Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER,
                    Roles.FINANCE_OFFICER), Set.of()),
    PAYMENT_EXCEPTIONS("Payment problems",
            "Payments received but not finished (no internet given, ledger not posted, outcome unknown).",
            Set.of(Roles.COMPANY_ADMIN, Roles.FINANCE_MANAGER, Roles.FINANCE_OFFICER), null),
    FEE_REMINDER("System fee",
            "System fee statements, due dates and suspension. Text reminders are sent as before.",
            Set.of(Roles.COMPANY_ADMIN, Roles.INVESTOR), null),
    /** Email only: the fee reminders already send a text when a statement is issued. */
    STATEMENT_READY("Statement ready",
            "Your month-end statement is ready, with its figures and a link to the PDF.",
            Set.of(Roles.INVESTOR), null),
    COMPANY_ONBOARDED("New company",
            "A company was added to the platform.",
            Set.of(Roles.SYSADMIN), null),
    NIGHTLY_BATCH_FAILED("Nightly batch failed",
            "The end-of-day run did not finish.",
            Set.of(Roles.SYSADMIN), null),
    MESSAGING_FAILURES("Messages not delivered",
            "Text messages or emails are failing or expiring unsent.",
            Set.of(Roles.SYSADMIN), null),
    SMS_CREDIT_LOW("SMS credit low",
            "The SMS account balance is below the alert threshold.",
            Set.of(Roles.SYSADMIN), null),
    /** To the new account itself; not something a person can switch off. */
    ACCOUNT_CREATED("Welcome",
            "Your account was created.",
            Set.of(), null),
    /**
     * A platform administrator writing to an investor. Not something the investor can switch
     * off; the administrator chooses email and/or text, and texts go out by InvestorMessageService.
     */
    INVESTOR_MESSAGE("Message from the platform",
            "A message from the platform administrators.",
            Set.of(), null);

    private final String label;
    private final String description;
    private final Set<String> roles;
    /** Roles that get a text message by default; null when no text message is offered. */
    private final Set<String> smsRoles;

    StaffAlertType(String label, String description, Set<String> roles, Set<String> smsRoles) {
        this.label = label;
        this.description = description;
        this.roles = roles;
        this.smsRoles = smsRoles;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public Set<String> roles() {
        return roles;
    }

    public boolean offersSms() {
        return smsRoles != null;
    }

    public boolean smsByDefault(String roleKey) {
        return smsRoles != null && roleKey != null && smsRoles.contains(roleKey);
    }

    /** Shown on a person's alert settings: the alerts their role can receive. */
    public boolean switchableFor(String roleKey) {
        return this != ACCOUNT_CREATED && roleKey != null && roles.contains(roleKey);
    }
}
