package io.github.adrianpinson.worldtemps.ui;

import io.github.adrianpinson.worldtemps.model.Reading;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.Location;
import io.github.adrianpinson.worldtemps.service.TemperatureAnalysis.Resolution;
import io.github.adrianpinson.worldtemps.importer.CsvTemperatureLoader;
import io.github.adrianpinson.worldtemps.weather.OpenMeteoClient;
import io.github.adrianpinson.worldtemps.weather.WeatherCache;
import io.github.adrianpinson.worldtemps.weather.WeatherLocation;
import static io.github.adrianpinson.worldtemps.weather.WeatherFixtures.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.chart.LineChart;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Real JavaFX controls and layout; run with mvn -Pui-tests verify under a display or Xvfb. */
class DashboardUiIT {
    private static final java.util.List<Throwable> UI_ERRORS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private DashboardView view;
    private Stage stage;
    @TempDir Path temporary;

    @BeforeAll static void startToolkit() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        Platform.startup(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> UI_ERRORS.add(error));
            Platform.setImplicitExit(false);
            ready.countDown();
        });
        assertTrue(ready.await(15, TimeUnit.SECONDS), "JavaFX did not start");
    }

    @BeforeEach void openDashboard() throws Exception {
        CompletableFuture<Void> loaded = fx(() -> {
            view = new DashboardView();
            stage = new Stage();
            Scene scene = new Scene(view, 1440, 1000);
            scene.getStylesheets().add(getClass().getResource("/ui/dashboard.css").toExternalForm());
            stage.setScene(scene);
            stage.show();
            return view.loadDemo();
        });
        loaded.get(15, TimeUnit.SECONDS);
        fx(() -> { view.applyCss(); view.layout(); return null; });
    }

    @AfterEach void closeDashboard() throws Exception {
        fx(() -> { view.close(); stage.close(); return null; });
        assertTrue(UI_ERRORS.isEmpty(), () -> "Uncaught JavaFX error: " + UI_ERRORS);
    }

    @AfterAll static void stopToolkit() {
        Platform.exit();
    }

    @Test void linkedFiltersUpdateCardsChartAndTable() throws Exception {
        fx(() -> {
            assertEquals("90", label("count-value").getText());
            assertFalse(button("apply-filters").isDisabled());
            combo("country-filter").setValue("UK");
            ComboBox<Location> cities = combo("city-filter");
            assertEquals(2, cities.getItems().size());
            cities.setValue(cities.getItems().get(1));
            date("from-date").setValue(LocalDate.of(2025, 1, 1));
            date("to-date").setValue(LocalDate.of(2025, 1, 1));
            button("apply-filters").fire();
            assertEquals("1", label("count-value").getText());
            assertEquals("37.0°", label("average-value").getText());
            assertEquals(1, table().getItems().size());
            assertEquals("London", table().getItems().get(0).city());
            assertEquals(1, chart().getData().size());
            assertEquals(1, chart().getData().get(0).getData().size());
            return null;
        });
    }

    @Test void resetShowsAllLocationsWithoutJoiningUnrelatedCitiesOnTheChart() throws Exception {
        fx(() -> {
            button("reset-filters").fire();
            assertEquals("270", label("count-value").getText());
            assertEquals(270, table().getItems().size());
            assertTrue(chart().getData().isEmpty());
            assertTrue(label("chart-empty").isVisible());
            assertEquals("All regions", combo("region-filter").getValue());
            return null;
        });
    }

    @Test void invalidDatesPreserveTheCurrentResultsAndResetRecovers() throws Exception {
        fx(() -> {
            date("from-date").setValue(LocalDate.of(2026, 1, 1));
            button("apply-filters").fire();
            assertTrue(label("filter-feedback").isVisible());
            assertEquals("90", label("count-value").getText());
            button("reset-filters").fire();
            date("from-date").getEditor().setText("not-a-date");
            button("apply-filters").fire();
            assertTrue(label("filter-feedback").isVisible());
            button("reset-filters").fire();
            assertFalse(label("filter-feedback").isVisible());
            assertEquals("270", label("count-value").getText());
            return null;
        });
    }

    @Test void emptyMatchesClearThePlotAndDoNotInventTemperatures() throws Exception {
        fx(() -> {
            date("from-date").setValue(LocalDate.of(2030, 1, 1));
            date("to-date").setValue(LocalDate.of(2030, 2, 1));
            button("apply-filters").fire();
            assertEquals("0", label("count-value").getText());
            assertEquals("—", label("average-value").getText());
            assertTrue(table().getItems().isEmpty());
            assertTrue(chart().getData().isEmpty());
            assertTrue(label("chart-empty").isVisible());
            return null;
        });
    }

    @Test void numericTemperatureSortingWorks() throws Exception {
        fx(() -> {
            var column = table().getColumns().get(5);
            column.setSortType(TableColumn.SortType.DESCENDING);
            table().getSortOrder().setAll(java.util.List.of(column));
            table().sort();
            assertEquals(89, table().getItems().get(0).averageTemperatureF());
            for (int i = 1; i < table().getItems().size(); i++) {
                assertTrue(table().getItems().get(i - 1).averageTemperatureF() >= table().getItems().get(i).averageTemperatureF());
            }
            return null;
        });
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="worldtemps.benchmark", matches="true")
    void measureBroadFilterThroughLayout() throws Exception {
        Path input = temporary.resolve("benchmark.csv");
        try (var writer = Files.newBufferedWriter(input)) {
            writer.write("Region,Country,State,City,Month,Day,Year,AvgTemperature\n");
            for (int day=0; day<1000; day++) {
                var date = LocalDate.of(2020,1,1).plusDays(day);
                for (int city=0; city<500; city++) {
                    writer.write("America,US,TX,City" + city + "," + date.getMonthValue() + ","
                            + date.getDayOfMonth() + "," + date.getYear() + "," + (city % 100) + "\n");
                }
            }
        }
        long start = System.nanoTime();
        fx(() -> view.importFile(input)).get(60, TimeUnit.SECONDS);
        long loaded = System.nanoTime();
        var complete = new CompletableFuture<Void>();
        fx(() -> {
            button("reset-filters").disabledProperty().addListener((obs,old,disabled) -> {
                if (!disabled) Platform.runLater(() -> {
                    view.applyCss();
                    view.layout();
                    complete.complete(null);
                });
            });
            button("reset-filters").fire();
            return null;
        });
        complete.get(30,TimeUnit.SECONDS);
        long end = System.nanoTime();
        fx(() -> {
            assertEquals("500,000", label("count-value").getText());
            assertEquals(1000, table().getItems().size());
            return null;
        });
        System.out.printf(java.util.Locale.ROOT,"import_ms=%.1f reset_through_layout_ms=%.1f%n",
                (loaded-start)/1e6,(end-loaded)/1e6);
    }

    @Test void largeImportPagesRowsAndExportsTheWholeSelection() throws Exception {
        Path input = temporary.resolve("large.csv");
        Files.writeString(input, "Region,Country,State,City,Month,Day,Year,AvgTemperature\n"
                + "America,US,TX,Longview,1,1,2025,50\n".repeat(5000)
                + "America,US,TX,LONGVIEW,1,2,2025,60\n");
        fx(() -> view.importFile(input)).get(20, TimeUnit.SECONDS);
        fx(() -> {
            assertEquals(1000, table().getItems().size());
            for (int page = 0; page < 5; page++) button("next-rows").fire();
            assertEquals(1, table().getItems().size());
            assertEquals(60, table().getItems().get(0).averageTemperatureF());
            assertTrue(button("next-rows").isDisabled());
            assertEquals(1, chart().getData().size());
            return null;
        });
        Path output = temporary.resolve("export.csv");
        fx(() -> view.exportReadings(output)).get(15, TimeUnit.SECONDS);
        assertEquals(5002, Files.readAllLines(output).size());
    }

    @Test void importsReportRejectionsAndFailuresKeepTheExistingDataset() throws Exception {
        Path file = temporary.resolve("data.csv");
        Files.writeString(file, "bad,header\n");
        CompletableFuture<Void> failed = fx(() -> view.importFile(file));
        assertThrows(java.util.concurrent.ExecutionException.class, () -> failed.get(15, TimeUnit.SECONDS));
        fx(() -> {
            assertEquals("90", label("count-value").getText());
            assertTrue(label("status-label").getText().contains("previous dataset retained"));
            assertFalse(button("import-csv").isDisabled());
            return null;
        });
        Files.writeString(file, "Region,Country,State,City,Month,Day,Year,AvgTemperature\n"
                + "Europe,UK,,London,1,1,2025,-99\nEurope,UK,,London,1,2,2025,40\n");
        fx(() -> view.importFile(file)).get(15, TimeUnit.SECONDS);
        fx(() -> {
            assertEquals("1", label("count-value").getText());
            assertEquals("40.0°", label("average-value").getText());
            assertTrue(label("status-label").getText().contains("1 rejected"));
            assertFalse(button("apply-filters").isDisabled());
            return null;
        });
    }

    @Test void layoutFitsAndCapturesTheActualDesktop() throws Exception {
        fx(() -> {
            view.applyCss();
            view.layout();
            WritableImage snapshot = view.snapshot(null, null);
            BufferedImage image = new BufferedImage((int) snapshot.getWidth(), (int) snapshot.getHeight(), BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    image.setRGB(x, y, snapshot.getPixelReader().getArgb(x, y));
                }
            }
            Path output = Path.of("target/ui/dashboard.png");
            Files.createDirectories(output.getParent());
            ImageIO.write(image, "png", output.toFile());
            assertTrue(chart().getWidth() > 600);
            stage.setWidth(1080);
            stage.setHeight(780);
            return null;
        });
        fx(() -> {
            view.applyCss();
            view.layout();
            assertTrue(button("apply-filters").getWidth() > 150);
            assertTrue(table().getWidth() > 600);
            assertFalse(label("count-value").getText().isBlank());
            return null;
        });
    }

    @Test void comparesThreeCitiesAndChangesAggregationWithoutChangingRawCounts() throws Exception {
        fx(() -> {
            chooseComparison("comparison-a", "London");
            chooseComparison("comparison-b", "Tokyo");
            button("compare-cities").fire();
            assertEquals("270", label("count-value").getText());
            assertEquals(270, table().getItems().size());
            assertEquals(3, chart().getData().size());
            assertEquals(270, chart().getData().stream().mapToInt(s -> s.getData().size()).sum());
            DashboardUiIT.this.<Resolution>combo("chart-resolution").setValue(Resolution.MONTHLY);
            assertEquals(9, chart().getData().stream().mapToInt(s -> s.getData().size()).sum());
            var monthly = chart().getData().get(0).getData();
            assertEquals(1, monthly.get(1).getXValue().longValue() - monthly.get(0).getXValue().longValue());
            var axis = (javafx.scene.chart.NumberAxis) chart().getXAxis();
            assertEquals(monthly.get(0).getXValue().doubleValue(), axis.getLowerBound());
            assertEquals(monthly.get(monthly.size() - 1).getXValue().doubleValue(), axis.getUpperBound());
            assertEquals("", axis.getTickLabelFormatter().toString(monthly.get(0).getXValue().doubleValue() - 0.2));
            assertEquals("270", label("count-value").getText());
            capture("comparison-analytics.png");
            DashboardUiIT.this.<Resolution>combo("chart-resolution").setValue(Resolution.YEARLY);
            assertEquals(3, chart().getData().stream().mapToInt(s -> s.getData().size()).sum());
            assertEquals(2025, chart().getData().get(0).getData().get(0).getXValue().intValue());
            assertEquals("2025", axis.getTickLabelFormatter().toString(2025));
            return null;
        });
    }

    @Test void comparisonDuplicatesDoNotInflateDataAndGeographicChangesClearInvalidChoices() throws Exception {
        fx(() -> {
            chooseComparison("comparison-a", "London");
            chooseComparison("comparison-b", "London");
            button("compare-cities").fire();
            assertEquals("180", label("count-value").getText());
            assertEquals(2, chart().getData().size());
            combo("country-filter").setValue("UK");
            button("apply-filters").fire();
            assertEquals("90", label("count-value").getText());
            assertTrue(chart().getData().isEmpty());
            assertNull(combo("comparison-a").getValue());
            assertNull(combo("comparison-b").getValue());
            return null;
        });
    }

    @Test void exportsTheDisplayedReadingsAndCompleteAggregatedChartAndRecoversFromWriteFailure() throws Exception {
        fx(() -> {
            chooseComparison("comparison-a", "London");
            button("compare-cities").fire();
            DashboardUiIT.this.<Resolution>combo("chart-resolution").setValue(Resolution.MONTHLY);
            return null;
        });
        Path raw = temporary.resolve("raw.csv");
        fx(() -> view.exportReadings(raw)).get(15, TimeUnit.SECONDS);
        var imported = new CsvTemperatureLoader().load(Files.newBufferedReader(raw));
        assertEquals(180, imported.data().size());
        Path chartData = temporary.resolve("chart.csv");
        fx(() -> view.exportChartData(chartData)).get(15, TimeUnit.SECONDS);
        assertEquals(7, Files.readAllLines(chartData).size());
        assertTrue(Files.readString(chartData).contains("MONTHLY"));
        var failed = fx(() -> view.exportReadings(temporary.resolve("missing-directory/output.csv")));
        assertThrows(java.util.concurrent.ExecutionException.class, () -> failed.get(15, TimeUnit.SECONDS));
        fx(() -> {
            assertTrue(label("filter-feedback").getText().contains("Export failed"));
            assertEquals("180", label("count-value").getText());
            assertFalse(button("import-csv").isDisabled());
            return null;
        });
    }

    private void chooseComparison(String id, String name) {
        ComboBox<Location> choices = combo(id);
        choices.setValue(choices.getItems().stream().filter(java.util.Objects::nonNull)
                .filter(location -> location.city().equals(name)).findFirst().orElseThrow());
    }

    @Test void weatherDataFlowsThroughComparisonsCardsAndCsvExport() throws Exception {
        var api = new OpenMeteoClient(uri -> daily("°F", "45,null,53"), new WeatherCache(temporary.resolve("cache")), CLOCK);
        fx(() -> {
            view.close();
            view = new DashboardView(api);
            stage.getScene().setRoot(view);
            return null;
        });
        fx(() -> view.loadWeather(CITIES, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 3))).get(15, TimeUnit.SECONDS);
        fx(() -> {
            assertEquals("6", label("count-value").getText());
            assertEquals("WEATHER API", label("source-badge").getText());
            assertEquals(3, chart().getData().size());
            assertTrue(label("status-label").getText().contains("3 unavailable days"));
            assertTrue(label("source-hint").getText().contains("Reanalysis"));
            assertFalse(button("find-weather").isDisabled());
            return null;
        });
        Path csv = temporary.resolve("weather.csv");
        fx(() -> view.exportReadings(csv)).get(15, TimeUnit.SECONDS);
        assertEquals(6, new CsvTemperatureLoader().load(Files.newBufferedReader(csv)).data().size());
    }

    @Test void failedWeatherRequestKeepsThePreviousDemoDataset() throws Exception {
        var api = new OpenMeteoClient(uri -> { throw new java.io.IOException("Connection unavailable"); }, new WeatherCache(temporary.resolve("cache")), CLOCK);
        fx(() -> {
            view.close();
            view = new DashboardView(api);
            stage.getScene().setRoot(view);
            return view.loadDemo();
        }).get(15, TimeUnit.SECONDS);
        var failure = fx(() -> view.loadWeather(java.util.List.of(LONGVIEW), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 3)));
        assertThrows(java.util.concurrent.ExecutionException.class, () -> failure.get(15, TimeUnit.SECONDS));
        fx(() -> {
            assertEquals("90", label("count-value").getText());
            assertEquals("DEMO DATA", label("source-badge").getText());
            assertTrue(label("status-label").getText().contains("previous dataset retained"));
            assertFalse(button("find-weather").isDisabled());
            return null;
        });
    }

    @Test void citySearchDialogSupportsExplicitSelectionDuplicatesAndDateValidation() throws Exception {
        var api = new OpenMeteoClient(uri -> GEOCODING, new WeatherCache(temporary.resolve("search-cache")), CLOCK);
        WeatherLoadDialog dialog = fx(() -> {
            WeatherLoadDialog candidate = new WeatherLoadDialog(api, stage);
            candidate.show();
            return candidate;
        });
        try {
            assertEquals(3, fx(() -> dialog.search("Longview")).get(15, TimeUnit.SECONDS).size());
            fx(() -> {
                var pane = dialog.getDialogPane();
                @SuppressWarnings("unchecked") ListView<WeatherLocation> results = (ListView<WeatherLocation>) pane.lookup("#weather-results");
                @SuppressWarnings("unchecked") ListView<WeatherLocation> selected = (ListView<WeatherLocation>) pane.lookup("#weather-chosen");
                Button add = (Button) pane.lookup("#weather-add");
                results.getSelectionModel().select(0);
                add.fire();
                add.fire();
                assertEquals(1, selected.getItems().size());
                results.getSelectionModel().select(1);
                add.fire();
                results.getSelectionModel().select(2);
                add.fire();
                assertEquals(3, selected.getItems().size());
                DatePicker end = (DatePicker) pane.lookup("#weather-end");
                end.setValue(LocalDate.of(2026, 11, 1));
                ((Button) pane.lookup("#weather-load")).fire();
                assertTrue(dialog.isShowing());
                assertTrue(((Label) pane.lookup("#weather-message")).getText().contains("valid dates"));
                ((DatePicker) pane.lookup("#weather-start")).setValue(LocalDate.of(2025, 1, 1));
                end.setValue(LocalDate.of(2025, 1, 3));
                ((Button) pane.lookup("#weather-load")).fire();
                assertFalse(dialog.isShowing());
                assertEquals(3, dialog.getResult().cities().size());
                return null;
            });
        } finally {
            fx(() -> { dialog.close(); return null; });
        }
    }

    @Test void expiredWeatherCacheIsLabeledAsOfflineInTheDashboard() throws Exception {
        WeatherCache cache = new WeatherCache(temporary.resolve("cache"));
        new OpenMeteoClient(uri -> DAILY, cache, CLOCK).load(java.util.List.of(LONGVIEW), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 3));
        var api = new OpenMeteoClient(uri -> { throw new java.io.IOException("Offline"); }, cache, java.time.Clock.offset(CLOCK, java.time.Duration.ofDays(8)));
        fx(() -> {
            view.close();
            view = new DashboardView(api);
            stage.getScene().setRoot(view);
            return view.loadWeather(java.util.List.of(LONGVIEW), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 3));
        }).get(15, TimeUnit.SECONDS);
        fx(() -> {
            assertEquals("OFFLINE CACHE", label("source-badge").getText());
            assertTrue(label("source-hint").getText().contains("out of date"));
            assertEquals("3", label("count-value").getText());
            return null;
        });
    }

    @Test void anomalyDialogCalculatesCoverageAndReportsMissingMonths() throws Exception {
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        var ready = new CompletableFuture<Void>();
        Dialog<Void> dialog = fx(() -> {
            assertFalse(button("analyze-anomalies").isDisabled());
            var city = new Location("US", "Texas", "Longview");
            var rows = java.util.List.of(
                    new Reading("America", "US", "Texas", "Longview", LocalDate.of(2020,1,1), 40),
                    new Reading("America", "US", "Texas", "Longview", LocalDate.of(2021,1,1), 45));
            var pane = AnomalyDialog.show(stage, city, 2020, 2021, () -> rows, worker);
            @SuppressWarnings("unchecked") TableView<io.github.adrianpinson.worldtemps.service.TemperatureAnomalies.Month> table =
                    (TableView<io.github.adrianpinson.worldtemps.service.TemperatureAnomalies.Month>) pane.getDialogPane().lookup("#anomaly-table");
            table.getItems().addListener((javafx.collections.ListChangeListener<io.github.adrianpinson.worldtemps.service.TemperatureAnomalies.Month>) change -> {
                if (table.getItems().size() == 12) ready.complete(null);
            });
            ((Button) pane.getDialogPane().lookup("#calculate-anomalies")).fire();
            return pane;
        });
        try {
            ready.get(15, TimeUnit.SECONDS);
            fx(() -> {
                TableView<?> table = (TableView<?>) dialog.getDialogPane().lookup("#anomaly-table");
                var first = (io.github.adrianpinson.worldtemps.service.TemperatureAnomalies.Month) table.getItems().get(0);
                assertEquals(5.0, first.anomalyF()); assertEquals(1, first.targetDays());
                assertEquals(31, first.targetExpectedDays());
                var missing = (io.github.adrianpinson.worldtemps.service.TemperatureAnomalies.Month) table.getItems().get(1);
                assertNull(missing.anomalyF());
                return null;
            });
        } finally { fx(() -> { dialog.close(); return null; }); worker.shutdownNow(); }
    }

    @Test void chartZoomKeepsFullSummaryTableAndExport() throws Exception {
        fx(() -> {
            date("chart-from").setValue(LocalDate.of(2025,1,10)); date("chart-to").setValue(LocalDate.of(2025,1,20));
            button("zoom-chart").fire();
            assertEquals(11, chart().getData().get(0).getData().size());
            assertEquals("90", label("count-value").getText()); assertEquals(90, table().getItems().size());
            return null;
        });
        Path exported = temporary.resolve("zoom-chart.csv");
        fx(() -> view.exportChartData(exported)).get(15,TimeUnit.SECONDS);
        assertEquals(91,Files.readAllLines(exported).size());
        fx(() -> { button("reset-zoom").fire(); assertEquals(90,chart().getData().get(0).getData().size()); return null; });
    }

    @Test void workspaceRestoresComparisonsZoomAndSyntheticProvenanceOffline() throws Exception {
        Path saved=temporary.resolve("portable.worldtemps");
        fx(() -> {
            chooseComparison("comparison-a","London");chooseComparison("comparison-b","Tokyo");button("compare-cities").fire();
            DashboardUiIT.this.<Resolution>combo("chart-resolution").setValue(Resolution.MONTHLY);
            date("chart-from").setValue(LocalDate.of(2025,2,1));date("chart-to").setValue(LocalDate.of(2025,2,28));button("zoom-chart").fire();
            return view.saveWorkspace(saved);
        }).get(15,TimeUnit.SECONDS);
        fx(() -> view.loadDemo()).get(15,TimeUnit.SECONDS);
        fx(() -> view.openWorkspace(saved)).get(15,TimeUnit.SECONDS);
        fx(() -> {
            assertEquals("270",label("count-value").getText());assertEquals(270,table().getItems().size());
            assertEquals(Resolution.MONTHLY,combo("chart-resolution").getValue());assertEquals(3,chart().getData().size());
            assertEquals(3,chart().getData().stream().mapToInt(series->series.getData().size()).sum());
            assertEquals(LocalDate.of(2025,2,1),date("chart-from").getValue());
            assertEquals("SAVED SYNTHETIC",label("source-badge").getText());
            assertTrue(label("source-hint").getText().contains("not refreshed"));return null;
        });
        Files.writeString(saved,"{broken}");
        assertThrows(java.util.concurrent.ExecutionException.class,()->fx(() -> view.openWorkspace(saved)).get(15,TimeUnit.SECONDS));
        fx(() -> {assertEquals("270",label("count-value").getText());assertEquals(3,chart().getData().size());return null;});
    }

    @Test void weatherWorkspaceRetainsProvenanceWithoutAnotherNetworkRequest() throws Exception {
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var client=new OpenMeteoClient(uri->{calls.incrementAndGet();return DAILY;}, new WeatherCache(temporary.resolve("workspace-cache")),CLOCK);
        fx(() -> {view.close();view=new DashboardView(client);stage.getScene().setRoot(view);return view.loadWeather(java.util.List.of(LONGVIEW),LocalDate.of(2025,1,1),LocalDate.of(2025,1,3));}).get(15,TimeUnit.SECONDS);
        Path saved=temporary.resolve("weather.worldtemps");
        fx(() -> view.saveWorkspace(saved)).get(15,TimeUnit.SECONDS);
        var document=io.github.adrianpinson.worldtemps.workspace.WorkspaceStore.load(saved);
        assertEquals("WEATHER",document.source().kind());assertTrue(document.source().details().contains("Coordinates:"));
        assertTrue(document.source().details().contains("Fetched:"));assertTrue(document.source().details().contains("CC BY 4.0"));
        int before=calls.get();fx(() -> view.openWorkspace(saved)).get(15,TimeUnit.SECONDS);assertEquals(before,calls.get());
        fx(() -> {assertEquals("SAVED WEATHER",label("source-badge").getText());assertEquals("3",label("count-value").getText());return null;});
    }

    private void capture(String filename) throws Exception {
        view.applyCss();
        view.layout();
        WritableImage snapshot = view.snapshot(null, null);
        BufferedImage image = new BufferedImage((int) snapshot.getWidth(), (int) snapshot.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, snapshot.getPixelReader().getArgb(x, y));
            }
        }
        Path output = Path.of("target/ui/" + filename);
        Files.createDirectories(output.getParent());
        ImageIO.write(image, "png", output.toFile());
    }

    private Label label(String id) { return (Label) view.lookup("#" + id); }
    private Button button(String id) { return (Button) view.lookup("#" + id); }
    private DatePicker date(String id) { return (DatePicker) view.lookup("#" + id); }
    @SuppressWarnings("unchecked") private <T> ComboBox<T> combo(String id) { return (ComboBox<T>) view.lookup("#" + id); }
    @SuppressWarnings("unchecked") private TableView<Reading> table() { return (TableView<Reading>) view.lookup("#readings-table"); }
    @SuppressWarnings("unchecked") private LineChart<Number, Number> chart() { return (LineChart<Number, Number>) view.lookup("#temperature-chart"); }

    private static <T> T fx(java.util.concurrent.Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(20, TimeUnit.SECONDS);
    }
}
