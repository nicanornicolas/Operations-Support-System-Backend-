package com.ikonex.ibs_api.common.audit;

public final class AuditModules {

    private AuditModules() {}

    public static final String AUTHENTICATION       = "Authentication";
    public static final String SYSTEM_SETUP         = "System Setup";
    public static final String NET_PACKAGES         = "Net Packages";
    public static final String CUSTOMER             = "Customer";
    public static final String PAYMENT_INTEGRATION  = "Payment Integration";
    public static final String NOTIFICATION         = "Notification";
    public static final String AUDIT_LOG            = "Audit Log";
    public static final String SYSTEM_USERS         = "System Users";
    public static final String TICKETS              = "User Tickets";
    public static final String FINANCE              = "Finance";
    public static final String ANALYTICS            = "Analytics";
    

    public static final class Sub {
        private Sub() {}
        public static final String LOGIN            = "Login";
        public static final String LOGOUT           = "Logout";
        public static final String CHANGE_PASSWORD  = "Change Password";
        public static final String NET_PACKAGE_VIEW   = "View Net Packages";
        public static final String NET_PACKAGE_CREATE = "Create Net Package";
        public static final String NET_PACKAGE_UPDATE = "Update Net Package";
        public static final String NET_PACKAGE_DELETE = "Delete Net Package";
        public static final String CUSTOMER_VIEW    = "View Customers";
        public static final String CUSTOMER_CREATE  = "Create Customer";
        public static final String CUSTOMER_UPDATE  = "Update Customer";
        public static final String CUSTOMER_DELETE  = "Delete Customer";
        public static final String PAYMENT_INITIATE = "Initiate Payment";
        public static final String PAYMENT_CALLBACK = "Payment Callback";
        public static final String PAYMENT_STATUS   = "Payment Status Check";
        public static final String NOTIFICATION_SEND   = "Send Notification";
        public static final String NOTIFICATION_VIEW   = "View Notifications";
        public static final String USER_VIEW        = "View Users";
        public static final String USER_CREATE      = "Create User";
        public static final String USER_UPDATE      = "Update User";
        public static final String USER_DELETE      = "Delete User"; 
        public static final String AUDIT_VIEW       = "View Audit Logs";
        public static final String TICKET_ASSIGN    = "Assign tickets";
        public static final String TICKET_STATUS_UPDATE  = "Update Ticket";
        public static final String TICKET_COMMENT = "Add comments";
        public static final String TICKET_VIEW = "view tickets" ;
        public static final String TICKET_CREATE = "add ticket";
        public static final String BOOTSTRAP = "Bootstrap";
        public static final String SYSADMIN_CREATE = "Create SysAdmin";
        public static final String ACCOUNT_UNLOCK = "Unlock Account";
        public static final String PASSWORD_RESET_BY_ADMIN = "Reset Password";
        public static final String PASSWORD_CHANGE = "Change Password";
        public static final String SIGNIN_CODE_CHECK = "Sign-in Code Check";
    }


    public static final class Action {
        private Action() {}
        public static final String GET    = "GET";
        public static final String POST   = "POST";
        public static final String PUT    = "PUT";
        public static final String DELETE = "DELETE";
        public static final String LOGIN  = "LOGIN";
        public static final String LOGOUT = "LOGOUT";
        public static final String PATCH = "Update";
    }
}
