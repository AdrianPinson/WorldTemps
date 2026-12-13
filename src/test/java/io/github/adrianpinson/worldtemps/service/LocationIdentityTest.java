package io.github.adrianpinson.worldtemps.service;

import io.github.adrianpinson.worldtemps.model.Reading;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.*;
import io.github.adrianpinson.worldtemps.service.TemperatureAnalysis.Resolution;
import io.github.adrianpinson.worldtemps.workspace.WorkspaceStore;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocationIdentityTest {
    @Test void aliasesShareAFilterSeriesAndWorkspaceButDifferentStatesStaySeparate() {
        LocalDate day = LocalDate.of(2025,1,1);
        var rows = List.of(new Reading("America","US","TX","Longview",day,50),
                new Reading("America","us","tx","LONGVIEW",day.plusDays(1),60),
                new Reading("America","US","WA","Longview",day,30));
        var query = new DashboardQuery(new TemperatureData(rows));
        var city = new Location("us","TX","longview");
        new WorkspaceStore.Settings("America","us",List.of(city),"","",Resolution.RAW,"","").validate(query);
        var result = query.apply(new Filter(null,null,city,null,null));
        assertEquals(2, query.locations(null,null).size());
        assertEquals(2, result.readings().size());
        assertEquals(55, result.summary().orElseThrow().average());
        assertEquals(1, result.summary().orElseThrow().cities());
        assertEquals(1, TemperatureAnalysis.analyze(result.readings(), Resolution.DAILY).size());
        assertEquals(1, DataQuality.inspect(rows).aliasGroups());
        assertEquals(new Location("US","","I").hashCode(), new Location("us","","ı").hashCode());
    }

    @Test void gapsAndExtraObservationsAreIndependent() {
        var d = LocalDate.of(2024,2,28);
        var r = new Reading("America","US","TX","A",d,1);
        var report = DataQuality.inspect(List.of(r,r,new Reading("America","US","TX","A",d.plusDays(2),3)));
        assertEquals(1, report.duplicateRows());
        assertEquals(1, report.missingDays());
    }
}
