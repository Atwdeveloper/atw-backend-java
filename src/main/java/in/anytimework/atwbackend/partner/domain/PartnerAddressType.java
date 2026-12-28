package in.anytimework.atwbackend.partner.domain;

/**
 * The two addresses a partner can have, at most one of each ({@code uq_partner_address_partner_type}). The
 * partner module's own copy of worker's {@code AddressType}: another module's domain enum is not part of its
 * public API, and a shared enum for two values would couple the modules for no real gain.
 */
public enum PartnerAddressType {
    PERMANENT,
    CURRENT
}
