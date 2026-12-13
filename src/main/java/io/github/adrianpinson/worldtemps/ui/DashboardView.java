package io.github.adrianpinson.worldtemps.ui;

import io.github.adrianpinson.worldtemps.importer.CsvTemperatureLoader;
import io.github.adrianpinson.worldtemps.importer.CsvTemperatureLoader.ImportResult;
import io.github.adrianpinson.worldtemps.exporter.CsvExporter;
import io.github.adrianpinson.worldtemps.model.Reading;
import io.github.adrianpinson.worldtemps.service.DashboardQuery;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.Filter;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.Location;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.Result;
import io.github.adrianpinson.worldtemps.service.TemperatureAnalysis;
import io.github.adrianpinson.worldtemps.service.ChartSampling;
import io.github.adrianpinson.worldtemps.service.TemperatureAnalysis.Resolution;
import io.github.adrianpinson.worldtemps.service.TemperatureData;
import io.github.adrianpinson.worldtemps.weather.OpenMeteoClient;
import io.github.adrianpinson.worldtemps.weather.WeatherLocation;
import io.github.adrianpinson.worldtemps.workspace.WorkspaceStore;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/** Desktop presentation layer. Filtering and summary calculations live in DashboardQuery. */
public final class DashboardView extends BorderPane implements AutoCloseable {
    private static final String ALL_REGIONS = "All regions";
    private static final String ALL_COUNTRIES = "All countries";
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US);
    private static final DateTimeFormatter TICK_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final int MAX_CHART_POINTS = 1000;

    private final ComboBox<String> region = new ComboBox<>();
    private final ComboBox<String> country = new ComboBox<>();
    private final ComboBox<Location> city = new ComboBox<>();
    private final ComboBox<Location> comparisonA = new ComboBox<>();
    private final ComboBox<Location> comparisonB = new ComboBox<>();
    private final ComboBox<Resolution> resolution = new ComboBox<>();
    private final Button anomalies = new Button("Analyze anomalies");
    private final Button compare = new Button("Compare cities");
    private final HBox comparisonControls = new HBox(10);
    private final MenuButton exportCsv = new MenuButton("Export CSV");
    private final MenuItem exportReadings = new MenuItem("Filtered readings…");
    private final MenuItem exportChart = new MenuItem("Chart data…");
    private final DatePicker chartFrom = new DatePicker();
    private final DatePicker chartTo = new DatePicker();
    private LocalDate zoomFrom, zoomTo;
    private final Button zoomChart = new Button("Zoom chart");
    private final Button resetZoom = new Button("Reset zoom");
    private final DatePicker from = new DatePicker();
    private final DatePicker to = new DatePicker();
    private final Button apply = new Button("Apply filters");
    private final Button reset = new Button("Reset filters");
    private final Button importCsv = new Button("↑  Import CSV");
    private final Button demo = new Button("Offline demo");
    private final Button findWeather = new Button("Find weather");
    private final Label attribution = new Label("Weather: Open-Meteo / ECMWF ERA5 (CC BY 4.0) · Location data: GeoNames");
    private final Button details = new Button("Import details");
    private final Label feedback = new Label();
    private final MenuButton workspaces = new MenuButton("Workspaces");
    private final MenuItem saveWorkspace = new MenuItem("Save workspace…");
    private final MenuItem openWorkspace = new MenuItem("Open workspace…");
    private WorkspaceStore.Source restoredSource;
    private final Label source = new Label("No dataset loaded");
    private final Label sourceHint = new Label("Import a CSV or explore the sample.");
    private final Label sourceBadge = new Label("NO DATA");
    private final Label status = new Label("Ready to explore");
    private final Label selectionLabel = new Label("Choose a location to get started");
    private final Label chartSubtitle = new Label("Select a city to view its temperature history.");
    private final Label chartNote = new Label("Each point is a source reading. No aggregation is applied.");
    private final Label tableCount = new Label("0 readings");
    private final Label averageValue = new Label("—");
    private final Label minimumValue = new Label("—");
    private final Label maximumValue = new Label("—");
    private final Label countValue = new Label("0");
    private final Label averageDetail = new Label("No matching data");
    private final Label minimumDetail = new Label("No matching data");
    private final Label maximumDetail = new Label("No matching data");
    private final Label countDetail = new Label("No locations selected");
    private final ProgressIndicator progress = new ProgressIndicator();
    private final NumberAxis dateAxis = new NumberAxis();
    private final LineChart<Number, Number> chart = new LineChart<>(dateAxis, new NumberAxis());
    private final TableView<Reading> table = new TableView<>();
    private final Label chartEmpty = new Label("Select a city to view its trend.");
    private final VBox filterContent = new VBox(13);
    private final ExecutorService imports = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "worldtemps-background-work");
        thread.setDaemon(true);
        return thread;
    });
    private DashboardQuery query;
    private ImportResult lastImport;
    private OpenMeteoClient.Dataset lastWeather;
    private final OpenMeteoClient weatherClient;
    private Result currentResult;
    private List<Location> selectedCities = List.of();
    private List<TemperatureAnalysis.Series> currentSeries = List.of();
    private boolean updating;
    private boolean busy;
    private boolean closed;
    private final MenuItem quality = new MenuItem("Data quality…");
    private final Button previousRows = new Button("Previous");
    private final Button nextRows = new Button("Next");
    private static final int PAGE_SIZE = 1000;
    private int page;
    private List<Reading> ordered = List.of();
    private Task<?> pendingAnalysis;
    private CompletableFuture<Void> rendered = CompletableFuture.completedFuture(null);


    public DashboardView() {
        this(new OpenMeteoClient());
    }

    public DashboardView(OpenMeteoClient weatherClient) {
        this.weatherClient = Objects.requireNonNull(weatherClient);
        getStyleClass().add("dashboard");
        setLeft(sidebar());
        setCenter(workspace());
        wireControls();
    }

    private VBox sidebar() {
        VBox sidebar = new VBox(20);
        sidebar.getStyleClass().add("sidebar");
        sidebar.setPrefWidth(236);
        sidebar.setMinWidth(236);
        sidebar.setMaxWidth(236);
        HBox brand = new HBox(10, globe(), label("WorldTemps", "brand"));
        brand.setAlignment(Pos.CENTER_LEFT);
        VBox brandBlock = new VBox(8, brand, label("A WORLD OF TEMPERATURE DATA", "brand-caption"));
        Label active = label("↗   Temperature explorer", "nav-active");
        active.setMaxWidth(Double.MAX_VALUE);
        region.setId("region-filter");
        country.setId("country-filter");
        city.setId("city-filter");
        city.setPromptText("All cities");
        from.setId("from-date");
        to.setId("to-date");
        for (ComboBox<?> box : List.of(region, country, city)) {
            box.setMaxWidth(Double.MAX_VALUE);
        }
        city.setCellFactory(list -> locationCell());
        city.setButtonCell(locationCell());
        for (DatePicker picker : List.of(from, to)) {
            picker.setMaxWidth(Double.MAX_VALUE);
            picker.setConverter(new StringConverter<>() {
                @Override public String toString(LocalDate date) {
                    return date == null ? "" : SHORT_DATE.format(date);
                }
                @Override public LocalDate fromString(String text) {
                    return text == null || text.isBlank() ? null : LocalDate.parse(text.trim(), SHORT_DATE);
                }
            });
            picker.setPromptText("Any date");
        }
        apply.setId("apply-filters");
        apply.getStyleClass().add("accent-button");
        reset.setId("reset-filters");
        reset.getStyleClass().add("sidebar-link");
        apply.setMaxWidth(Double.MAX_VALUE);
        reset.setMaxWidth(Double.MAX_VALUE);
        feedback.setId("filter-feedback");
        feedback.setWrapText(true);
        feedback.getStyleClass().add("feedback");
        feedback.setVisible(false);
        feedback.managedProperty().bind(feedback.visibleProperty());
        filterContent.getChildren().addAll(label("REFINE YOUR VIEW", "eyebrow-light"),
                field("Region", region), field("Country", country), field("City", city),
                field("From", from), field("To", to), apply, reset, feedback);
        ScrollPane filterScroll = new ScrollPane(filterContent);
        filterScroll.getStyleClass().add("filter-scroll");
        filterScroll.setFitToWidth(true);
        filterScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(filterScroll, Priority.ALWAYS);
        source.getStyleClass().add("source-title");
        source.setWrapText(true);
        sourceHint.getStyleClass().add("source-hint");
        sourceHint.setWrapText(true);
        details.getStyleClass().add("sidebar-link");
        details.setDisable(true);
        details.setMaxWidth(Double.MAX_VALUE);
        workspaces.setId("workspaces"); workspaces.setMaxWidth(Double.MAX_VALUE);
        workspaces.getStyleClass().add("secondary-button");
        workspaces.getItems().addAll(saveWorkspace, openWorkspace, quality);
        quality.setId("data-quality");
        quality.setOnAction(event -> {
            DashboardQuery snapshot = query;
            if (snapshot == null || busy) return;
            setBusy(true);
            Task<String> audit = new Task<>() {
                @Override protected String call() { return snapshot.quality().describe(); }
            };
            audit.setOnSucceeded(e -> {
                setBusy(false);
                if (!closed) showDetails("Data quality", audit.getValue());
            });
            audit.setOnFailed(e -> { setBusy(false); error("Could not analyze the dataset."); });
            imports.submit(audit);
        });
        saveWorkspace.setDisable(true);
        VBox sourcePanel = new VBox(8, label("DATA SOURCE", "eyebrow-light"), source, sourceHint, details, workspaces);
        sourcePanel.getStyleClass().add("source-panel");
        sidebar.getChildren().addAll(brandBlock, active, filterScroll, sourcePanel);
        filterContent.setDisable(true);
        return sidebar;
    }

    private ScrollPane workspace() {
        VBox main = new VBox(20);
        main.setPadding(new Insets(26, 30, 20, 30));
        main.getStyleClass().add("workspace");
        VBox titles = new VBox(6, label("WORKSPACE  /  EXPLORER", "eyebrow"),
                label("Temperature explorer", "page-title"), selectionLabel);
        selectionLabel.getStyleClass().add("muted");
        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        sourceBadge.getStyleClass().add("source-badge");
        sourceBadge.setId("source-badge");
        sourceHint.setId("source-hint");
        demo.getStyleClass().add("secondary-button");
        demo.setId("load-demo");
        importCsv.getStyleClass().add("secondary-button");
        importCsv.setId("import-csv");
        findWeather.setId("find-weather");
        findWeather.getStyleClass().add("primary-button");
        progress.setPrefSize(20, 20);
        progress.setMaxSize(20, 20);
        progress.setVisible(false);
        progress.managedProperty().bind(progress.visibleProperty());
        HBox actions = new HBox(8, progress, sourceBadge, demo, importCsv, findWeather);
        actions.setAlignment(Pos.CENTER_RIGHT);
        HBox header = new HBox(16, titles, headerSpacer, actions);
        header.setAlignment(Pos.CENTER_LEFT);

        averageValue.setId("average-value");
        minimumValue.setId("minimum-value");
        maximumValue.setId("maximum-value");
        countValue.setId("count-value");
        HBox cards = new HBox(14,
                metric("AVERAGE TEMPERATURE", averageValue, averageDetail, true),
                metric("LOWEST READING", minimumValue, minimumDetail, false),
                metric("HIGHEST READING", maximumValue, maximumDetail, false),
                metric("VALID READINGS", countValue, countDetail, false));
        chart.setId("temperature-chart");
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setCreateSymbols(true);
        chart.setHorizontalZeroLineVisible(false);
        chart.setVerticalZeroLineVisible(false);
        chart.setVerticalGridLinesVisible(false);
        chart.setMinHeight(210);
        chart.setPrefHeight(225);
        dateAxis.setForceZeroInRange(false);
        dateAxis.setAnimated(false);
        dateAxis.setTickLabelFormatter(new StringConverter<>() {
            @Override public String toString(Number number) {
                if ((resolution.getValue() == Resolution.YEARLY || resolution.getValue() == Resolution.MONTHLY)
                        && Math.abs(number.doubleValue() - Math.rint(number.doubleValue())) > 0.000001) {
                    return "";
                }
                if (resolution.getValue() == Resolution.YEARLY) {
                    return Integer.toString(number.intValue());
                }
                if (resolution.getValue() == Resolution.MONTHLY) {
                    long month = number.longValue();
                    LocalDate date = LocalDate.of((int) Math.floorDiv(month, 12), (int) Math.floorMod(month, 12) + 1, 1);
                    return DateTimeFormatter.ofPattern("MMM uuuu", Locale.US).format(date);
                }
                LocalDate date = LocalDate.ofEpochDay(number.longValue());
                if (dateAxis.getUpperBound() - dateAxis.getLowerBound() > 366) {
                    return DateTimeFormatter.ofPattern("MMM uuuu", Locale.US).format(date);
                }
                return TICK_DATE.format(date);
            }
            @Override public Number fromString(String text) {
                throw new UnsupportedOperationException("Chart axis is read-only");
            }
        });
        NumberAxis temperatureAxis = (NumberAxis) chart.getYAxis();
        temperatureAxis.setForceZeroInRange(false);
        temperatureAxis.setAnimated(false);
        temperatureAxis.setLabel("Temperature (°F)");
        VBox chartHeading = new VBox(4, label("Temperature over time", "section-title"), chartSubtitle);
        chartSubtitle.getStyleClass().add("muted");
        resolution.setId("chart-resolution");
        resolution.getItems().setAll(Resolution.values());
        resolution.setValue(Resolution.RAW);
        resolution.getStyleClass().add("analysis-select");
        resolution.setPrefWidth(170);
        resolution.setAccessibleText("Chart aggregation");
        Region chartSpacer = new Region();
        HBox.setHgrow(chartSpacer, Priority.ALWAYS);
        HBox chartHeader = new HBox(12, chartHeading, chartSpacer, resolution);
        chartHeader.setAlignment(Pos.CENTER_LEFT);
        comparisonA.setId("comparison-a");
        comparisonB.setId("comparison-b");
        int comparisonNumber = 1;
        for (ComboBox<Location> box : List.of(comparisonA, comparisonB)) {
            box.setCellFactory(list -> comparisonCell());
            box.setButtonCell(comparisonCell());
            box.setPromptText("No comparison");
            box.setAccessibleText("Comparison city " + comparisonNumber++);
            box.getStyleClass().add("analysis-select");
            box.setPrefWidth(220);
            box.setMinWidth(145);
            HBox.setHgrow(box, Priority.ALWAYS);
        }
        compare.setId("compare-cities");
        compare.getStyleClass().add("secondary-button");
        comparisonControls.getChildren().addAll(label("Compare with", "muted"), comparisonA, comparisonB, compare, anomalies);
        comparisonControls.setAlignment(Pos.CENTER_LEFT);
        comparisonControls.setDisable(true);
        chartEmpty.setId("chart-empty");
        chartEmpty.getStyleClass().add("empty-message");
        chartEmpty.setWrapText(true);
        chart.setVisible(false);
        StackPane plot = new StackPane(chart, chartEmpty);
        chartNote.getStyleClass().add("caption");
        chartNote.setWrapText(true);
        for (Button button : List.of(anomalies, zoomChart, resetZoom)) button.getStyleClass().add("secondary-button");
        chartFrom.getStyleClass().add("chart-date"); chartTo.getStyleClass().add("chart-date");
        chartFrom.setId("chart-from"); chartTo.setId("chart-to");
        chartFrom.setAccessibleText("Chart start date"); chartTo.setAccessibleText("Chart end date");
        chartFrom.setPromptText("Start date"); chartTo.setPromptText("End date");
        chartFrom.setPrefWidth(145); chartTo.setPrefWidth(145);
        zoomChart.setId("zoom-chart"); resetZoom.setId("reset-zoom");
        HBox zoomControls = new HBox(8, new Label("Chart window"), chartFrom, chartTo, zoomChart, resetZoom);
        zoomControls.setAlignment(Pos.CENTER_LEFT);
        VBox chartCard = new VBox(8, chartHeader, comparisonControls, zoomControls, plot, chartNote);
        chartCard.getStyleClass().add("surface");

        buildTable();
        Region tableSpacer = new Region();
        HBox.setHgrow(tableSpacer, Priority.ALWAYS);
        tableCount.setId("table-count");
        tableCount.getStyleClass().add("subtle-badge");
        exportCsv.setId("export-csv");
        exportCsv.getStyleClass().add("export-button");
        exportCsv.getItems().addAll(exportReadings, exportChart);
        exportCsv.setDisable(true);
        HBox tableHeader = new HBox(12, label("Explore the readings", "section-title"), tableSpacer, tableCount, previousRows, nextRows, exportCsv);
        previousRows.setId("previous-rows");
        nextRows.setId("next-rows");
        previousRows.setOnAction(e -> displayPage(page - 1));
        nextRows.setOnAction(e -> displayPage(page + 1));
        for (Button button : List.of(previousRows, nextRows)) {
            button.managedProperty().bind(button.visibleProperty());
            button.setVisible(false);
        }
        tableHeader.setAlignment(Pos.CENTER_LEFT);
        VBox tableCard = new VBox(12, tableHeader, table, label("Click a column heading to sort. All temperatures are in Fahrenheit.", "caption"));
        tableCard.getStyleClass().add("surface");
        status.setId("status-label");
        status.getStyleClass().add("caption");
        attribution.getStyleClass().add("caption");
        attribution.setWrapText(true);
        attribution.setVisible(false);
        attribution.managedProperty().bind(attribution.visibleProperty());
        main.getChildren().addAll(header, cards, chartCard, tableCard, status, attribution);
        ScrollPane scroll = new ScrollPane(main);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("main-scroll");
        return scroll;
    }

    private void buildTable() {
        table.setId("readings-table");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setFixedCellSize(35);
        table.setPrefHeight(210);
        table.setMinHeight(175);
        table.setPlaceholder(label("No readings match these filters. Try a wider date range.", "empty-message"));
        TableColumn<Reading, LocalDate> date = column("Date", Reading::date, 120);
        table.getColumns().add(date);
        table.getColumns().add(column("City", Reading::city, 150));
        table.getColumns().add(column("State", r -> r.state().isBlank() ? "—" : r.state(), 110));
        table.getColumns().add(column("Country", Reading::country, 110));
        table.getColumns().add(column("Region", Reading::region, 160));
        TableColumn<Reading, Double> temperature = column("Temperature", Reading::averageTemperatureF, 140);
        temperature.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(Double value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty || value == null ? null : String.format(Locale.US, "%.1f °F", value));
                getStyleClass().remove("temperature-cell");
                getStyleClass().add("temperature-cell");
            }
        });
        table.getColumns().add(temperature);
        table.setSortPolicy(view -> {
            if (currentResult != null) {
                var sort = view.getComparator();
                // Query ranges are already sorted by date. Avoid allocating a cell per comparison.
                boolean chronological = view.getSortOrder().size() == 1 && view.getSortOrder().get(0) == date
                        && date.getSortType() == TableColumn.SortType.ASCENDING;
                ordered = sort == null || chronological ? currentResult.readings()
                        : currentResult.readings().stream().sorted(sort).toList();
                displayPage(0);
            }
            return true;
        });
        table.getSortOrder().add(date);
    }

    private static <T> TableColumn<Reading, T> column(String title, Function<Reading, T> value, double width) {
        TableColumn<Reading, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        column.setMinWidth(75);
        return column;
    }

    private void wireControls() {
        region.setOnAction(e -> {
            if (!updating && query != null) {
                updating = true;
                String previous = selectedCountry();
                country.getItems().setAll(query.countries(selectedRegion()));
                country.getItems().add(0, ALL_COUNTRIES);
                country.setValue(previous != null && country.getItems().contains(previous) ? previous : ALL_COUNTRIES);
                updateLocations();
                updating = false;
            }
        });
        country.setOnAction(e -> {
            if (!updating && query != null) {
                updating = true;
                updateLocations();
                updating = false;
            }
        });
        zoomChart.setOnAction(event -> {
            try {
                chartFrom.commitValue(); chartTo.commitValue();
                if (chartFrom.getValue() != null && chartTo.getValue() != null && chartFrom.getValue().isAfter(chartTo.getValue()))
                    throw new IllegalArgumentException("Chart start must be on or before chart end.");
                zoomFrom=chartFrom.getValue(); zoomTo=chartTo.getValue();
                if (currentResult != null) plot(currentSeries, selectedCities);
            } catch (RuntimeException invalid) { chartNote.setText("Enter valid chart dates with start on or before end."); }
        });
        resetZoom.setOnAction(event -> {
            zoomFrom=null; zoomTo=null; chartFrom.setValue(null); chartTo.setValue(null);
            if (currentResult != null) plot(currentSeries, selectedCities);
        });
        apply.setOnAction(e -> applyFilters());
        compare.setOnAction(e -> applyFilters());
        anomalies.setId("analyze-anomalies");
        anomalies.setOnAction(e -> {
            if (query == null || city.getValue() == null) return;
            DashboardQuery snapshot = query;
            Location selected = city.getValue();
            AnomalyDialog.show(getScene().getWindow(), selected, query.firstDate().orElseThrow().getYear(),
                    query.lastDate().orElseThrow().getYear(),
                    () -> snapshot.apply(new Filter(null, null, selected, null, null)).readings(), imports);
        });
        city.setOnAction(e -> {
            if (!updating) {
                if (city.getValue() == null) {
                    comparisonA.setValue(null);
                    comparisonB.setValue(null);
                }
                comparisonControls.setDisable(busy || city.getValue() == null);
            }
        });
        resolution.setOnAction(e -> {
            if (currentResult != null && !updating) {
                renderChart(currentResult.readings(), selectedCities);
            }
        });
        exportReadings.setOnAction(e -> chooseExport(false));
        exportChart.setOnAction(e -> chooseExport(true));
        reset.setOnAction(e -> resetFilters(false));
        demo.setOnAction(e -> loadDemo());
        findWeather.setOnAction(e -> openWeatherLoader());
        importCsv.setOnAction(e -> {
            FileChooser picker = new FileChooser();
            picker.setTitle("Import temperature data");
            picker.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv", "*.CSV"));
            var file = picker.showOpenDialog(getScene().getWindow());
            if (file != null) {
                importFile(file.toPath());
            }
        });
        details.setOnAction(e -> showImportDetails());
        saveWorkspace.setOnAction(event -> chooseWorkspace(true));
        openWorkspace.setOnAction(event -> chooseWorkspace(false));
    }

    private void updateLocations() {
        Location previous = city.getValue();
        city.getItems().setAll(query.locations(selectedRegion(), selectedCountry()));
        city.getItems().add(0, null);
        city.setValue(previous != null && city.getItems().contains(previous) ? previous : null);
        for (ComboBox<Location> box : List.of(comparisonA, comparisonB)) {
            Location selected = box.getValue();
            box.getItems().setAll(query.locations(selectedRegion(), selectedCountry()));
            box.getItems().add(0, null);
            box.setValue(city.getValue() != null && box.getItems().contains(selected) ? selected : null);
        }
        comparisonControls.setDisable(busy || city.getValue() == null);
    }

    private String selectedRegion() {
        return ALL_REGIONS.equals(region.getValue()) ? null : region.getValue();
    }

    private String selectedCountry() {
        return ALL_COUNTRIES.equals(country.getValue()) ? null : country.getValue();
    }

    private void resetFilters(boolean selectFirstCity) {
        initializeFilters(selectFirstCity);
        applyFilters();
    }

    private void initializeFilters(boolean selectFirstCity) {
        if (query == null) {
            return;
        }
        updating = true;
        region.getItems().setAll(query.regions());
        region.getItems().add(0, ALL_REGIONS);
        region.setValue(ALL_REGIONS);
        country.getItems().setAll(query.countries(null));
        country.getItems().add(0, ALL_COUNTRIES);
        country.setValue(ALL_COUNTRIES);
        city.setValue(null);
        comparisonA.setValue(null);
        comparisonB.setValue(null);
        resolution.setValue(Resolution.RAW);
        updateLocations();
        if (selectFirstCity && city.getItems().size() > 1) {
            Location initial = city.getItems().stream().filter(Objects::nonNull)
                    .filter(location -> location.city().equals("Longview")).findFirst()
                    .orElse(city.getItems().get(1));
            city.setValue(initial);
        }
        comparisonControls.setDisable(busy || city.getValue() == null);
        from.setValue(query.firstDate().orElse(null));
        to.setValue(query.lastDate().orElse(null));
        from.getEditor().setText(from.getConverter().toString(from.getValue()));
        to.getEditor().setText(to.getConverter().toString(to.getValue()));
        updating = false;
    }

    private void applyFilters() {
        if (query == null) {
            return;
        }
        try {
            from.commitValue();
            to.commitValue();
            Filter filter = new Filter(selectedRegion(), selectedCountry(), city.getValue(), from.getValue(), to.getValue());
            List<Location> comparisons = java.util.stream.Stream.of(comparisonA.getValue(), comparisonB.getValue())
                    .filter(Objects::nonNull).distinct().toList();
            DashboardQuery data = query;
            var locations = java.util.stream.Stream.concat(java.util.stream.Stream.ofNullable(filter.location()),
                    comparisons.stream()).distinct().toList();
            var level = resolution.getValue();
            if (pendingAnalysis != null) pendingAnalysis.cancel();
            var done = new CompletableFuture<Void>();
            rendered = done;
            Runnable resetZoomRange = () -> {
                zoomFrom=null; zoomTo=null; chartFrom.setValue(null); chartTo.setValue(null);
                selectedCities=locations;
                feedback.setVisible(false);
            };
            if (data.size() <= 5000) {
                var result = data.apply(filter, comparisons);
                resetZoomRange.run();
                currentResult = result;
                render(result, filter.location(), analyze(result.readings(), locations, level));
                done.complete(null);
                return;
            }
            setBusy(true);
            Task<Analysis> task = new Task<>() {
                @Override protected Analysis call() {
                    var result = data.apply(filter, comparisons);
                    if (isCancelled()) return null;
                    return new Analysis(result, analyze(result.readings(), locations, level));
                }
            };
            pendingAnalysis = task;
            task.setOnCancelled(e -> done.cancel(false));
            task.setOnSucceeded(e -> {
                if (closed || pendingAnalysis != task || query != data) { done.cancel(false); return; }
                pendingAnalysis = null;
                resetZoomRange.run();
                currentResult = task.getValue().result();
                render(currentResult, filter.location(), task.getValue().series());
                setBusy(false);
                done.complete(null);
            });
            task.setOnFailed(e -> {
                if (!closed && pendingAnalysis == task) {
                    pendingAnalysis = null;
                    setBusy(false);
                    error("Analysis failed: " + task.getException().getMessage());
                }
                done.completeExceptionally(task.getException());
            });
            imports.submit(task);
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            error(e instanceof java.time.DateTimeException
                    ? "Enter a valid date, such as Jan 1, 2025." : e.getMessage());
        }
    }

    private record Analysis(Result result, List<TemperatureAnalysis.Series> series) { }

    private void displayPage(int target) {
        page = Math.max(0, Math.min(target, Math.max(0, (ordered.size() - 1) / PAGE_SIZE)));
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, ordered.size());
        table.getItems().setAll(ordered.subList(start, end));
        boolean paged = ordered.size() > PAGE_SIZE;
        previousRows.setVisible(paged);
        previousRows.setDisable(start == 0);
        nextRows.setVisible(paged);
        nextRows.setDisable(end == ordered.size());
        tableCount.setText(paged ? String.format(Locale.US, "%,d–%,d of %,d", start+1, end, ordered.size())
                : String.format(Locale.US, "%,d matching readings", ordered.size()));
    }

    private void render(Result result, Location location, List<TemperatureAnalysis.Series> series) {
        table.sort();
        selectionLabel.setText(selectedCities.size() > 1 ? selectedCities.size() + " cities compared · Shared date range · Fahrenheit"
                : location == null ? "All matching locations · Fahrenheit" : location + " · Fahrenheit");
        var summary = result.summary();
        averageValue.setText(summary.map(s -> degrees(s.average())).orElse("—"));
        minimumValue.setText(summary.map(s -> degrees(s.minimum())).orElse("—"));
        maximumValue.setText(summary.map(s -> degrees(s.maximum())).orElse("—"));
        countValue.setText(String.format(Locale.US, "%,d", result.readings().size()));
        averageDetail.setText(summary.isPresent() ? "Mean of matching readings" : "No matching data");
        minimumDetail.setText(extremeDetail(result.readings(), true));
        maximumDetail.setText(extremeDetail(result.readings(), false));
        countDetail.setText(summary.map(s -> s.cities() + (s.cities() == 1 ? " city" : " cities") + " in this selection")
                .orElse("No matching locations"));
        plot(series, selectedCities);
    }

    private void renderChart(List<Reading> readings, List<Location> locations) {
        Resolution level = resolution.getValue();
        if (readings.size() <= 5000 || locations.isEmpty()) {
            plot(analyze(readings, locations, level), locations);
            return;
        }
        setBusy(true);
        Task<List<TemperatureAnalysis.Series>> task = new Task<>() {
            @Override protected List<TemperatureAnalysis.Series> call() {
                return analyze(readings, locations, level);
            }
        };
        pendingAnalysis = task;
        task.setOnSucceeded(event -> {
            if (closed || pendingAnalysis != task) return;
            pendingAnalysis = null;
            plot(task.getValue(), locations);
            setBusy(false);
        });
        task.setOnFailed(event -> {
            if (closed || pendingAnalysis != task) return;
            pendingAnalysis = null;
            setBusy(false);
            error("Could not refresh the chart.");
        });
        imports.submit(task);
    }

    private static List<TemperatureAnalysis.Series> analyze(List<Reading> readings, List<Location> locations, Resolution level) {
        return locations.isEmpty() ? List.of() : TemperatureAnalysis.analyze(readings, level).stream()
                .sorted(java.util.Comparator.comparingInt(series -> locations.indexOf(series.location()))).toList();
    }

    private void plot(List<TemperatureAnalysis.Series> seriesData, List<Location> locations) {
        chart.getData().clear();
        Resolution level = resolution.getValue();
        currentSeries = seriesData;
        List<TemperatureAnalysis.Series> visibleSeries = currentSeries.stream().map(series ->
                new TemperatureAnalysis.Series(series.location(), series.resolution(), series.points().stream()
                        .filter(point -> (zoomFrom == null || !point.end().isBefore(zoomFrom)) && (zoomTo == null || !point.start().isAfter(zoomTo))).toList()))
                .filter(series -> !series.points().isEmpty()).toList();
        boolean visible = !visibleSeries.isEmpty();
        chart.setVisible(visible);
        chart.setLegendVisible(currentSeries.size() > 1);
        chartEmpty.setVisible(!visible);
        chartSubtitle.setText(locations.isEmpty() ? "Choose a city in the filters to see its trend."
                : locations.size() == 1 ? locations.get(0).toString() : locations.size() + " cities · " + level);
        chartEmpty.setText(locations.isEmpty() ? "Select a city to view its trend.\nThe table and summaries show all matching locations."
                : "No readings in this date range.\nTry widening your filters.");
        chartNote.setText(level == Resolution.RAW
                ? "Each point is a source reading. Lines connect observations; missing dates are not filled."
                : "Period means use only filtered source readings, including duplicates. Cards and table stay based on raw readings.");
        refreshExportState();
        if (zoomFrom != null || zoomTo != null) chartNote.setText("Chart-only date zoom. Table, summaries, and exports still cover the full filter range.");
        if (!visible) {
            return;
        }
        long start = visibleSeries.stream().flatMap(series -> series.points().stream())
                .mapToLong(point -> chartPosition(point.start(), level)).min().orElseThrow();
        long end = visibleSeries.stream().flatMap(series -> series.points().stream())
                .mapToLong(point -> chartPosition(point.start(), level)).max().orElseThrow();
        dateAxis.setAutoRanging(false);
        double padding = level == Resolution.MONTHLY || level == Resolution.YEARLY ? (start == end ? 1 : 0) : 1;
        dateAxis.setLowerBound(start - padding);
        dateAxis.setUpperBound(end + padding);
        dateAxis.setTickUnit(Math.max(1, Math.ceil((end - start) / 6.0)));
        boolean limited = false;
        for (TemperatureAnalysis.Series citySeries : visibleSeries) {
            var points = citySeries.points();
            var plotted = ChartSampling.sample(points, MAX_CHART_POINTS);
            limited |= points.size() > MAX_CHART_POINTS;
            XYChart.Series<Number, Number> series = new XYChart.Series<>();
            series.setName(citySeries.location().toString());
            for (var value : plotted) {
                XYChart.Data<Number, Number> point = new XYChart.Data<>(chartPosition(value.start(), level), value.average());
                String text = String.format(Locale.US, "%s%n%s to %s%nMean: %.1f °F · Min: %.1f °F · Max: %.1f °F%n%d source readings",
                        citySeries.location(), value.start(), value.end(), value.average(), value.minimum(), value.maximum(), value.count());
                point.nodeProperty().addListener((observable, oldNode, node) -> {
                    if (node != null) {
                        node.setAccessibleHelp(text);
                        Tooltip.install(node, new Tooltip(text));
                    }
                });
                series.getData().add(point);
            }
            chart.getData().add(series);
        }
        if (limited) {
            chartNote.setText("Full chart window sampled to at most 1,000 points per city, preserving endpoints and bucket extrema of mean values. Zoom for detail; table, summaries, and exports retain all filtered data.");
        }
    }

    private void refreshExportState() {
        zoomChart.setDisable(busy || query == null); resetZoom.setDisable(busy || query == null);
        quality.setDisable(busy || query == null);
        saveWorkspace.setDisable(busy || query == null); workspaces.setDisable(busy);
        exportReadings.setDisable(currentResult == null || currentResult.readings().isEmpty());
        exportChart.setDisable(currentSeries.isEmpty());
        exportCsv.setDisable(busy || currentResult == null || currentResult.readings().isEmpty());
    }

    private static long chartPosition(LocalDate date, Resolution level) {
        return switch (level) {
            case RAW, DAILY -> date.toEpochDay();
            case MONTHLY -> (long) date.getYear() * 12 + date.getMonthValue() - 1;
            case YEARLY -> date.getYear();
        };
    }

    private void chooseExport(boolean chartData) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(chartData ? "Export chart data" : "Export filtered readings");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        chooser.setInitialFileName(chartData ? "worldtemps-" + resolution.getValue().name().toLowerCase(Locale.ROOT) + ".csv"
                : "worldtemps-readings.csv");
        var file = chooser.showSaveDialog(getScene().getWindow());
        if (file != null) {
            if (chartData) {
                exportChartData(file.toPath());
            } else {
                exportReadings(file.toPath());
            }
        }
    }

    public CompletableFuture<Void> exportReadings(Path path) {
        List<Reading> snapshot = ordered;
        if (snapshot.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("No readings to export."));
        }
        return export(path, () -> CsvExporter.writeReadings(path, snapshot));
    }

    public CompletableFuture<Void> exportChartData(Path path) {
        List<TemperatureAnalysis.Series> snapshot = currentSeries;
        if (snapshot.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Select a city with matching data before exporting the chart."));
        }
        return export(path, () -> CsvExporter.writeChart(path, snapshot));
    }

    private CompletableFuture<Void> export(Path path, ExportAction action) {
        if (closed || busy) {
            return CompletableFuture.failedFuture(new IllegalStateException("Another operation is running or the dashboard is closed."));
        }
        CompletableFuture<Void> completion = new CompletableFuture<>();
        setBusy(true);
        feedback.setVisible(false);
        status.setText("Exporting " + path.getFileName() + "…");
        Task<Void> task = new Task<>() {
            @Override protected Void call() throws IOException {
                action.write();
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false);
            status.setText("Exported " + path.getFileName() + " · Fahrenheit · Current filtered view");
            completion.complete(null);
        });
        task.setOnFailed(e -> {
            setBusy(false);
            error("Export failed: " + Objects.toString(task.getException().getMessage(), "Choose another location."));
            status.setText("Export failed · dashboard data retained");
            completion.completeExceptionally(task.getException());
        });
        imports.submit(task);
        return completion;
    }

    @FunctionalInterface private interface ExportAction {
        void write() throws IOException;
    }

    private static String extremeDetail(List<Reading> readings, boolean minimum) {
        var comparator = java.util.Comparator.comparingDouble(Reading::averageTemperatureF);
        return (minimum ? readings.stream().min(comparator) : readings.stream().max(comparator))
                .map(r -> TICK_DATE.format(r.date()) + " · " + r.city()).orElse("No matching data");
    }

    public CompletableFuture<Void> loadDemo() {
        return load(() -> new InputStreamReader(Objects.requireNonNull(
                getClass().getResourceAsStream("/data/sample-temperatures.csv")), StandardCharsets.UTF_8),
                "WorldTemps sample", true);
    }

    public CompletableFuture<Void> importFile(Path path) {
        return load(() -> Files.newBufferedReader(path, StandardCharsets.UTF_8), path.getFileName().toString(), false);
    }

    public void openWeatherLoader() {
        if (busy || closed) { return; }
        new WeatherLoadDialog(weatherClient, getScene().getWindow()).showAndWait()
                .ifPresent(request -> loadWeather(request.cities(), request.start(), request.end()));
    }

    public CompletableFuture<Void> loadWeather(List<WeatherLocation> locations, LocalDate start, LocalDate end) {
        if (busy || closed) {
            return CompletableFuture.failedFuture(new IllegalStateException("Another operation is running or the dashboard is closed."));
        }
        List<WeatherLocation> selection = List.copyOf(locations);
        CompletableFuture<Void> completion = new CompletableFuture<>();
        setBusy(true);
        feedback.setVisible(false);
        status.setText("Loading historical weather…");
        Task<PreparedWeather> task = new Task<>() {
            @Override protected PreparedWeather call() throws Exception {
                OpenMeteoClient.Dataset data = weatherClient.load(selection, start, end);
                return new PreparedWeather(data, new DashboardQuery(new TemperatureData(data.readings())));
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false);
            if (closed) { completion.cancel(false); return; }
            restoredSource = null;
            lastWeather = task.getValue().data();
            lastImport = null;
            query = task.getValue().query();
            filterContent.setDisable(false);
            source.setText("Open-Meteo / ERA5");
            long offline = lastWeather.cities().stream().filter(c -> c.origin() == OpenMeteoClient.Origin.OFFLINE_CACHE).count();
            long cached = lastWeather.cities().stream().filter(c -> c.origin() != OpenMeteoClient.Origin.NETWORK).count();
            sourceHint.setText("Reanalysis · daily means · " + cached + " cached cities"
                    + (offline > 0 ? " · Offline cache may be out of date" : ""));
            sourceBadge.setText(offline > 0 ? "OFFLINE CACHE" : "WEATHER API");
            sourceBadge.getStyleClass().remove("imported-badge");
            sourceBadge.getStyleClass().add("imported-badge");
            attribution.setVisible(true);
            details.setText("Source details");
            details.setDisable(false);
            status.setText(String.format(Locale.US, "Loaded %,d daily means · %,d unavailable days · %d cities · Fahrenheit%s",
                    lastWeather.readings().size(), lastWeather.missingDays(), lastWeather.cities().size(),
                    offline > 0 ? " · Offline cached data" : ""));
            initializeFilters(true);
            List<Location> labels = lastWeather.cities().stream().map(c -> new Location(c.location().country(),
                    c.location().state(), c.location().city())).toList();
            city.setValue(labels.get(0));
            comparisonA.setValue(labels.size() > 1 ? labels.get(1) : null);
            comparisonB.setValue(labels.size() > 2 ? labels.get(2) : null);
            from.setValue(start);
            to.setValue(end);
            applyFilters();
            rendered.whenComplete((unused, failure) -> {
                if (failure == null) completion.complete(null);
                else completion.completeExceptionally(failure);
            });
        });
        task.setOnFailed(e -> {
            setBusy(false);
            if (!closed) {
                error("Weather load failed: " + Objects.toString(task.getException().getMessage(), "Try again later."));
                status.setText(query == null ? "No dataset loaded · Try Offline demo" : "Weather load failed · previous dataset retained");
            }
            completion.completeExceptionally(task.getException());
        });
        imports.submit(task);
        return completion;
    }

    private void chooseWorkspace(boolean save) {
        FileChooser chooser = new FileChooser(); chooser.setTitle(save ? "Save analysis workspace" : "Open analysis workspace");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("WorldTemps workspace", "*.worldtemps"));
        chooser.setInitialFileName("analysis.worldtemps");
        var file = save ? chooser.showSaveDialog(getScene().getWindow()) : chooser.showOpenDialog(getScene().getWindow());
        if (file != null) { if (save) saveWorkspace(file.toPath()); else openWorkspace(file.toPath()); }
    }

    public CompletableFuture<Void> saveWorkspace(Path path) {
        if (query == null || busy || closed) return CompletableFuture.failedFuture(new IllegalStateException("Load data and finish the current operation first."));
        try {
            from.commitValue(); to.commitValue(); chartFrom.commitValue(); chartTo.commitValue();
            List<Location> cities = city.getValue() == null ? List.of() : java.util.stream.Stream.of(city.getValue(), comparisonA.getValue(), comparisonB.getValue()).filter(Objects::nonNull).distinct().toList();
            var settings = new WorkspaceStore.Settings(Objects.requireNonNullElse(selectedRegion(), ""), Objects.requireNonNullElse(selectedCountry(), ""), cities,
                    WorkspaceStore.text(from.getValue()), WorkspaceStore.text(to.getValue()), resolution.getValue(),
                    WorkspaceStore.text(zoomFrom), WorkspaceStore.text(zoomTo));
            settings.validate(query);
            DashboardQuery data = query;
            var origin = restoredSource != null ? restoredSource : new WorkspaceStore.Source(lastWeather != null ? "WEATHER" : sourceBadge.getText().equals("DEMO DATA") ? "SYNTHETIC" : "CSV", source.getText(), sourceDetailsText());
            return export(path, () -> {
                var rows = data.apply(new Filter(null,null,null,null,null)).readings().stream().map(WorkspaceStore.Row::of).toList();
                WorkspaceStore.save(path, new WorkspaceStore.Document(1, rows, settings, origin));
            }).thenRun(() -> status.setText("Saved portable workspace " + path.getFileName() + " · All loaded data and analysis settings"));
        } catch (RuntimeException invalid) { error("Workspace save failed: " + invalid.getMessage()); return CompletableFuture.failedFuture(invalid); }
    }

    public CompletableFuture<Void> openWorkspace(Path path) {
        if (busy || closed) return CompletableFuture.failedFuture(new IllegalStateException("Finish the current operation first."));
        CompletableFuture<Void> completion = new CompletableFuture<>();
        setBusy(true); feedback.setVisible(false); status.setText("Opening workspace…");
        Task<PreparedWorkspace> task = new Task<>() {
            @Override protected PreparedWorkspace call() throws Exception {
                var document = WorkspaceStore.load(path);
                var data = new DashboardQuery(new TemperatureData(document.data()));
                document.settings().validate(data);
                return new PreparedWorkspace(document,data);
            }
        };
        task.setOnSucceeded(event -> {
            setBusy(false);
            if (closed) { completion.cancel(false); return; }
            var document = task.getValue().document(); var saved = document.settings();
            query = task.getValue().query(); restoredSource = document.source(); lastImport = null; lastWeather = null;
            source.setText(document.source().label()); sourceHint.setText("Saved snapshot · " + document.source().kind() + " · Original source was not refreshed");
            sourceBadge.setText("SAVED " + document.source().kind()); details.setText("Source details"); details.setDisable(false);
            attribution.setVisible(document.source().kind().equals("WEATHER"));
            initializeFilters(false); updating=true;
            region.setValue(saved.region().isEmpty() ? ALL_REGIONS : saved.region());
            country.getItems().setAll(query.countries(selectedRegion())); country.getItems().add(0,ALL_COUNTRIES);
            country.setValue(saved.country().isEmpty() ? ALL_COUNTRIES : saved.country()); updateLocations();
            city.setValue(saved.cities().isEmpty() ? null : saved.cities().get(0));
            comparisonA.setValue(saved.cities().size()>1 ? saved.cities().get(1) : null);
            comparisonB.setValue(saved.cities().size()>2 ? saved.cities().get(2) : null);
            resolution.setValue(saved.resolution()); from.setValue(WorkspaceStore.date(saved.from())); to.setValue(WorkspaceStore.date(saved.to()));
            from.getEditor().setText(from.getConverter().toString(from.getValue())); to.getEditor().setText(to.getConverter().toString(to.getValue()));
            updating=false; applyFilters();
            rendered.whenComplete((unused, failure) -> {
                if (failure != null) { completion.completeExceptionally(failure); return; }
                zoomFrom=WorkspaceStore.date(saved.chartFrom()); zoomTo=WorkspaceStore.date(saved.chartTo());
                chartFrom.setValue(zoomFrom); chartTo.setValue(zoomTo); plot(currentSeries,selectedCities);
                filterContent.setDisable(false); comparisonControls.setDisable(city.getValue()==null);
                status.setText("Opened saved workspace " + path.getFileName() + " · Snapshot data, no network request");
                completion.complete(null);
            });
        });
        task.setOnFailed(event -> {
            setBusy(false); if (!closed) { error("Workspace could not be opened: " + task.getException().getMessage()); status.setText("Workspace load failed · Previous dataset retained"); }
            completion.completeExceptionally(task.getException());
        });
        imports.submit(task); return completion;
    }
    private record PreparedWorkspace(WorkspaceStore.Document document, DashboardQuery query) { }

    private CompletableFuture<Void> load(ReaderSource reader, String name, boolean synthetic) {
        if (closed || busy) {
            return CompletableFuture.failedFuture(new IllegalStateException("An import is already running or the dashboard is closed."));
        }
        CompletableFuture<Void> completion = new CompletableFuture<>();
        setBusy(true);
        feedback.setVisible(false);
        status.setText("Loading " + name + "…");
        Task<PreparedImport> task = new Task<>() {
            @Override protected PreparedImport call() throws IOException {
                try (Reader input = reader.open()) {
                    ImportResult result = new CsvTemperatureLoader().load(input);
                    if (result.data().size() == 0) {
                        throw new IOException("No valid readings were found. Check the CSV values and try again.");
                    }
                    return new PreparedImport(result, new DashboardQuery(result.data()));
                }
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false);
            if (closed) {
                completion.cancel(false);
                return;
            }
            restoredSource = null;
            lastImport = task.getValue().data();
            lastWeather = null;
            attribution.setVisible(false);
            details.setText("Import details");
            query = task.getValue().query();
            filterContent.setDisable(false);
            source.setText(name);
            sourceHint.setText(synthetic ? "Synthetic demo · not historical observations."
                    : String.format(Locale.US, "%,d valid · %,d rejected records", lastImport.data().size(), lastImport.rejectedRows()));
            sourceBadge.setText(synthetic ? "DEMO DATA" : "CSV DATA");
            sourceBadge.getStyleClass().remove("imported-badge");
            if (!synthetic) {
                sourceBadge.getStyleClass().add("imported-badge");
            }
            status.setText(String.format(Locale.US, "Loaded %,d readings · %,d rejected · Fahrenheit%s",
                    lastImport.data().size(), lastImport.rejectedRows(), synthetic ? " · Synthetic demonstration data" : ""));
            details.setDisable(false);
            resetFilters(true);
            rendered.whenComplete((unused, failure) -> {
                if (failure == null) completion.complete(null);
                else completion.completeExceptionally(failure);
            });
        });
        task.setOnFailed(e -> {
            setBusy(false);
            if (!closed) {
                error("Import failed: " + Objects.toString(task.getException().getMessage(), "Check the CSV format."));
                status.setText(query == null ? "No dataset loaded" : "Import failed · previous dataset retained");
            }
            completion.completeExceptionally(task.getException());
        });
        imports.submit(task);
        return completion;
    }

    private void setBusy(boolean value) {
        busy = value;
        importCsv.setDisable(value);
        demo.setDisable(value);
        findWeather.setDisable(value);
        filterContent.setDisable(value || query == null);
        resolution.setDisable(value);
        zoomChart.setDisable(value || query == null); resetZoom.setDisable(value || query == null);
        comparisonControls.setDisable(value || city.getValue() == null);
        refreshExportState();
        progress.setVisible(value);
    }

    private void error(String message) {
        feedback.setText(message);
        feedback.setVisible(true);
    }

    private void showImportDetails() { showDetails("Source details", sourceDetailsText()); }

    private String sourceDetailsText() {
        if (restoredSource != null) return "Saved snapshot · not refreshed from the original source.\n\n" + restoredSource.details();
        if (lastWeather != null) {
            StringBuilder text = new StringBuilder("Historical daily mean temperatures, not station observations or forecasts.\n"
                    + "Source: Open-Meteo / ECMWF ERA5 reanalysis, CC BY 4.0.\n"
                    + "https://open-meteo.com/en/docs/historical-weather-api\n"
                    + "Locations: GeoNames via Open-Meteo. https://www.geonames.org/\n\n");
            lastWeather.cities().forEach(city -> text.append(city.location()).append('\n')
                    .append("Coordinates: ").append(city.location().latitude()).append(", ").append(city.location().longitude())
                    .append("\nTimezone: ").append(city.location().timezone()).append("\nOrigin: ").append(city.origin())
                    .append("\nFetched: ").append(city.fetchedAt()).append("\nUnavailable days: ").append(city.missingDays())
                    .append(city.cacheSaved() ? "" : "\nCould not save a local cache copy.").append("\n\n"));
            return text.toString();
        }
        if (lastImport == null) return "No source details available.";
        StringBuilder text = new StringBuilder(String.format(Locale.US, "Accepted: %,d%nRejected: %,d%n%n",
                lastImport.data().size(), lastImport.rejectedRows()));
        lastImport.issues().forEach(issue -> text.append("Record ").append(issue.recordNumber()).append(": ")
                .append(issue.reason()).append('\n'));
        if (lastImport.rejectedRows() > lastImport.issues().size()) {
            text.append("\nOnly the first 20 rejected-record diagnostics are shown.");
        }
        if (lastImport.rejectedRows() == 0) {
            text.append("All records passed import validation.");
        }
        return text.toString();
    }

    private void showDetails(String title, String text) {
        TextArea content = new TextArea(text);
        content.setEditable(false);
        content.setWrapText(true);
        content.setPrefSize(520, 280);
        Dialog<Void> dialog = new Dialog<>();
        dialog.initOwner(getScene().getWindow());
        dialog.setTitle(title);
        dialog.setHeaderText(source.getText());
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.showAndWait();
    }

    private static ListCell<Location> comparisonCell() {
        return locationCell("No comparison");
    }

    private static ListCell<Location> locationCell() {
        return locationCell("All cities");
    }

    private static ListCell<Location> locationCell(String emptyLabel) {
        return new ListCell<>() {
            @Override protected void updateItem(Location location, boolean empty) {
                super.updateItem(location, empty);
                setText(empty ? null : location == null ? emptyLabel : location.toString());
            }
        };
    }

    private static VBox field(String name, Control control) {
        Label caption = label(name, "filter-label");
        caption.setLabelFor(control);
        return new VBox(6, caption, control);
    }

    private static VBox metric(String title, Label value, Label description, boolean highlighted) {
        value.getStyleClass().add("metric-value");
        description.getStyleClass().add("metric-detail");
        value.setMinWidth(0);
        description.setMinWidth(0);
        VBox card = new VBox(9, label(title, "metric-title"), value, description);
        card.getStyleClass().add("metric-card");
        if (highlighted) {
            card.getStyleClass().add("metric-highlight");
        }
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(card, Priority.ALWAYS);
        card.setPrefWidth(220);
        return card;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        return label;
    }

    private static String degrees(double value) {
        return String.format(Locale.US, "%.1f°", value);
    }

    private static Pane globe() {
        Circle disc = new Circle(18, 18, 18, Color.web("#f6a45d"));
        Circle outline = new Circle(18, 18, 10, Color.TRANSPARENT);
        outline.setStroke(Color.web("#172b3b"));
        outline.setStrokeWidth(1.4);
        Line horizontal = new Line(8, 18, 28, 18);
        horizontal.setStroke(Color.web("#172b3b"));
        javafx.scene.shape.Ellipse meridian = new javafx.scene.shape.Ellipse(18, 18, 4, 10);
        meridian.setFill(Color.TRANSPARENT);
        meridian.setStroke(Color.web("#172b3b"));
        Pane icon = new Pane(disc, outline, horizontal, meridian);
        icon.setMinSize(36, 36);
        icon.setMaxSize(36, 36);
        return icon;
    }

    @Override public void close() {
        closed = true;
        if (pendingAnalysis != null) pendingAnalysis.cancel();
        imports.shutdownNow();
    }

    @FunctionalInterface private interface ReaderSource {
        Reader open() throws IOException;
    }

    private record PreparedImport(ImportResult data, DashboardQuery query) { }
    private record PreparedWeather(OpenMeteoClient.Dataset data, DashboardQuery query) { }
}
