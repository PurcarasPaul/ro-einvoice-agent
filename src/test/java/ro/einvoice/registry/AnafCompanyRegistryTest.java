package ro.einvoice.registry;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class AnafCompanyRegistryTest {

    /** Shape of a real v9 answer (a public institution, recorded 2026-11-20), trimmed. */
    private static final String FOUND = """
            {"found":[{"date_generale":{"data":"2026-11-20","cui":4267117,"denumire":"MUNICIPIUL BUCUREŞTI",
            "adresa":"MUNICIPIUL BUCUREŞTI, SECTOR 5, BLD. REGINA ELISABETA, NR.47","codPostal":"50013",
            "nrRegCom":"","statusRO_e_Factura":true},
            "inregistrare_scop_Tva":{"scpTVA":false,"perioade_TVA":[]},
            "stare_inactiv":{"statusInactivi":false},
            "adresa_sediu_social":{"sdenumire_Localitate":"Sector 5 Mun. Bucureşti","sdenumire_Strada":"Bld. Regina Elisabeta",
            "snumar_Strada":"47","scod_JudetAuto":"B","sdetalii_Adresa":"","scod_Postal":"50013"}}],"notFound":[]}
            """;

    @Test
    void mapsTheV9AnswerToCiusRoReadyFields() {
        var r = new AnafCompanyRegistry().parse("4267117", FOUND, LocalDate.of(2026, 11, 20));
        assertThat(r).isInstanceOf(LookupResult.Found.class);
        CompanyInfo c = ((LookupResult.Found) r).company();
        assertThat(c.name()).isEqualTo("MUNICIPIUL BUCUREŞTI");
        assertThat(c.vatRegistered()).isFalse();
        assertThat(c.vatId()).isNull();
        assertThat(c.eFacturaRegistered()).isTrue();
        assertThat(c.address().subdivision()).isEqualTo("RO-B");
        assertThat(c.address().city()).isEqualTo("SECTOR5");             // BR-RO-100 form
        assertThat(c.address().street()).isEqualTo("Bld. Regina Elisabeta nr. 47");
    }

    @Test
    void notFoundAnswer() {
        var r = new AnafCompanyRegistry().parse("9100001233", "{\"found\":[],\"notFound\":[9100001233]}", LocalDate.now());
        assertThat(r).isInstanceOf(LookupResult.NotFound.class);
    }

    @Test
    void invalidCuiIsRejectedWithoutANetworkCall() {
        var r = new AnafCompanyRegistry(java.net.URI.create("http://127.0.0.1:9/never"), java.time.Duration.ZERO,
                java.time.Clock.systemUTC()).lookup("RO4267118");
        assertThat(r).isInstanceOf(LookupResult.InvalidCui.class);
    }

    @Test
    void anAnswerWithoutAResultIsUnavailableNotNotFound() {
        var r = new AnafCompanyRegistry().parse("4267117", "{\"cod\":500,\"message\":\"eroare interna\"}", LocalDate.now());
        assertThat(r).isInstanceOf(LookupResult.Unavailable.class);
    }
}
