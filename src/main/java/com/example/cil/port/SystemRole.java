package com.example.cil.port;

/**
 * The role a connected system plays. The core and the ownership rules talk about roles, never
 * about vendors, so swapping the CRM changes an adapter, not the core.
 */
public enum SystemRole {
    /** System of record for sales (today: Salesforce). */
    SALES,
    /** Marketing system (today: HubSpot). */
    MARKETING
}
