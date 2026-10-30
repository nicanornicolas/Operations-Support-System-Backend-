package com.ikonex.ibs_api.notification.staffalerts;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One alert to raise.
 *
 * @param type     what happened
 * @param tenantId the company it concerns; null for the platform itself (platform admins)
 * @param eventKey the same key raised twice for the same company sends nothing the second time
 * @param subject  email subject
 * @param body     email text; a line with the link to the screen is added
 * @param link     path of the screen to open, e.g. "/network/outages"; may be null
 * @param smsText  text message, for those who get one; null for none
 * @param audience who receives it
 */
public record StaffAlert(StaffAlertType type, UUID tenantId, String eventKey, String subject, String body,
                         String link, String smsText, Audience audience) {

    /**
     * Who receives an alert.
     *
     * @param roles             role keys of the company's staff (all stations)
     * @param stationRoles      role keys of the staff of {@code stationIdxno}; staff with no
     *                          station (the whole company) are included
     * @param stationIdxno      the station, for {@code stationRoles}
     * @param routerIdxno       the investor who owns this router now receives it as well
     * @param userIds           named accounts (users.idxno), e.g. the agent a ticket is assigned to
     * @param investorId        this investor's accounts, and the investor's own email
     * @param platformAdmins    the platform admins
     */
    public record Audience(Set<String> roles, Set<String> stationRoles, Long stationIdxno, Long routerIdxno,
                           List<Long> userIds, UUID investorId, boolean platformAdmins) {

        public static Audience roles(Set<String> roles) {
            return new Audience(roles, Set.of(), null, null, List.of(), null, false);
        }

        public static Audience platform() {
            return new Audience(Set.of(), Set.of(), null, null, List.of(), null, true);
        }

        public Audience withStation(Set<String> stationRoles, Long stationIdxno) {
            return new Audience(roles, stationRoles, stationIdxno, routerIdxno, userIds, investorId, platformAdmins);
        }

        public Audience withRouterOwner(Long routerIdxno) {
            return new Audience(roles, stationRoles, stationIdxno, routerIdxno, userIds, investorId, platformAdmins);
        }

        public Audience withUsers(List<Long> userIds) {
            return new Audience(roles, stationRoles, stationIdxno, routerIdxno, userIds, investorId, platformAdmins);
        }

        public Audience withInvestor(UUID investorId) {
            return new Audience(roles, stationRoles, stationIdxno, routerIdxno, userIds, investorId, platformAdmins);
        }
    }
}
