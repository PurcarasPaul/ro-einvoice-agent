package ro.einvoice.registry;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Registry backed by a JSON file of synthetic companies (the eval golden set). */
public final class FixtureCompanyRegistry implements CompanyRegistry {

    private final Map<String, CompanyInfo> byCui;

    public FixtureCompanyRegistry(List<CompanyInfo> companies) {
        this.byCui = companies.stream().collect(Collectors.toUnmodifiableMap(CompanyInfo::cui, Function.identity()));
    }

    public static FixtureCompanyRegistry load(Path json) {
        try {
            List<CompanyInfo> list = JsonMapper.builder().build()
                    .readValue(Files.readString(json), new TypeReference<List<CompanyInfo>>() {
                    });
            return new FixtureCompanyRegistry(list);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read company fixtures " + json, e);
        }
    }

    @Override
    public LookupResult lookup(String cui) {
        var invalid = CompanyRegistry.checkInput(cui);
        if (invalid != null) {
            return invalid;
        }
        String digits = ro.einvoice.validation.RomanianCui.normalize(cui).orElseThrow();
        CompanyInfo c = byCui.get(digits);
        return c == null ? new LookupResult.NotFound(digits) : new LookupResult.Found(c);
    }
}
