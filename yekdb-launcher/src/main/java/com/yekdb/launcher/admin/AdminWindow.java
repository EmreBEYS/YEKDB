package com.yekdb.launcher.admin;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class AdminWindow {
    private static AdminWindow current;
    private final Stage stage = new Stage();
    private final BorderPane root = new BorderPane();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final TabPane tabs = new TabPane();
    private final Tab overview = new Tab("Genel bakış");
    private final Tab query = new Tab("SQL ve sonuçlar");
    private final Label databases = label("", "metric");
    private final Label tables = label("", "metric");
    private final Label columns = label("", "metric");
    private final Label objectName = label("", "title");
    private final Label resultSource = label("", "muted");
    private final TableView<ColumnInfo> structure = new TableView<>();
    private final Button sample = primary("İlk 100 satır", () -> preview(this.selectedTable));
    private String selectedTable;
    private final Map<TreeItem<String>,String> objects = new IdentityHashMap<>();
    private final TextArea editor = new TextArea();
    private final TextField filter = new TextField();
    private final TreeView<String> tree = new TreeView<>();
    private final TableView<List<String>> grid = new TableView<>();
    private final Label status = label("", "status");
    private final Label context = label("", "accent");
    private final Label count = label("", "muted");
    private final Button export = button("CSV kaydet", this::save);
    private final Path defaultFolder;
    private AdminSession session;
    private AdminSession.Catalog catalog;
    private boolean local, busy;
    private String connection;
    private final Map<TreeItem<String>,Runnable> actions = new IdentityHashMap<>();

    public static void open(Path folder) {
        if (current == null) current = new AdminWindow(folder);
        current.stage.show();
        current.stage.setIconified(false);
        current.stage.toFront();
    }

    public static boolean localOpen() { return current != null && current.local; }

    private AdminWindow(Path folder) {
        defaultFolder = folder;
        var scene = new Scene(root, 1160, 730);
        scene.getStylesheets().add(getClass().getResource("/css/admin.css").toExternalForm());
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN), this::run);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F5), this::run);
        stage.setScene(scene);
        stage.setTitle("YekDBAdmin");
        stage.getIcons().add(new Image(getClass().getResourceAsStream("/assets/yekdb-logo.png")));
        stage.setMinWidth(940);
        stage.setMinHeight(620);
        stage.setOnCloseRequest(e -> {
            if (busy || !confirmClose()) { e.consume(); return; }
            if (session != null) {
                e.consume();
                disconnect(true);
            } else finish();
        });
        filter.setPromptText("Veritabanı, tablo veya sütun");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(overview, query);
        tree.getSelectionModel().selectedItemProperty().addListener((o,old,item) -> {
            String table = objects.get(item);
            if (table != null) {
                inspect(table);
                tabs.getSelectionModel().select(overview);
            }
        });
        var name = new TableColumn<ColumnInfo,String>("Sütun adı");
        name.setCellValueFactory(v -> new ReadOnlyStringWrapper(v.getValue().name()));
        var type = new TableColumn<ColumnInfo,String>("Veri tipi");
        type.setCellValueFactory(v -> new ReadOnlyStringWrapper(v.getValue().type()));
        structure.getColumns().add(name);
        structure.getColumns().add(type);
        structure.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        filter.textProperty().addListener((o,a,b) -> rebuild());
        tree.setShowRoot(false);
        tree.setOnMouseClicked(e -> { if (e.getClickCount()==2 && e.getButton()==MouseButton.PRIMARY && e.getTarget()!=tree) activate(); });
        tree.setOnKeyPressed(e -> { if (e.getCode()==KeyCode.ENTER) activate(); });
        editor.setPromptText("SQL yazın veya soldaki bir tabloya çift tıklayın.");
        editor.getStyleClass().add("editor");
        grid.setPlaceholder(label("Sorgu sonuçları burada görünecek.", "muted"));
        grid.getSelectionModel().setCellSelectionEnabled(true);
        grid.setOnKeyPressed(e -> {
            if (e.isShortcutDown() && e.getCode()==KeyCode.C && !grid.getSelectionModel().getSelectedCells().isEmpty()) {
                var cell = grid.getSelectionModel().getSelectedCells().get(0);
                var clip = new ClipboardContent();
                clip.putString(Objects.toString(cell.getTableColumn().getCellData(cell.getRow()),"NULL"));
                Clipboard.getSystemClipboard().setContent(clip);
            }
        });
        root.setBottom(status);
        status.setWrapText(true); status.setMaxHeight(85);
        login();
    }

    private static Label label(String text,String style) {
        var l = new Label(text); l.getStyleClass().add(style); return l;
    }
    private static Button button(String text,Runnable click) {
        var b = new Button(text); b.setOnAction(e -> click.run()); return b;
    }
    private static Button primary(String text,Runnable click) {
        var b = button(text,click); b.getStyleClass().add("primary"); return b;
    }
    private static Region space() {
        var r = new Region(); HBox.setHgrow(r,Priority.ALWAYS); return r;
    }
    private static HBox bar(Node... nodes) {
        var box = new HBox(10,nodes); box.setAlignment(Pos.CENTER_LEFT); return box;
    }
    private static VBox panel(Node... nodes) {
        var box = new VBox(14,nodes); box.getStyleClass().add("panel"); return box;
    }
    private HBox header(Node... nodes) {
        var logo = new ImageView(stage.getIcons().getFirst());
        logo.setFitWidth(34); logo.setFitHeight(34);
        var head = bar(logo,label("YekDBAdmin","brand"),space());
        head.getChildren().addAll(nodes);
        head.getStyleClass().add("head");
        return head;
    }
    private void login() {
        root.setTop(header(label("VERİTABANI YÖNETİMİ","muted")));
        var path = new TextField(defaultFolder.toString());
        HBox.setHgrow(path,Priority.ALWAYS);
        var browse = button("Seç…", () -> {
            File dir = new DirectoryChooser().showDialog(stage);
            if (dir != null) path.setText(dir.toString());
        });
        var localButton = primary("Klasörü aç", () -> {
            if (path.getText().isBlank()) { message("Klasör seçin.",true); return; }
            String value = path.getText().strip();
            connect(true, value, s -> s.local(Path.of(value)));
        });
        var note = label("Aynı klasörü kullanan terminali veya sunucuyu önce kapatın. Yeni klasör gerekirse oluşturulur.","muted");
        note.setWrapText(true); note.setMinHeight(42);
        var disk = panel(label("01    YEREL","accent"), label("Veri klasörü","title"),
                bar(path,browse),note,localButton);
        var port = new TextField("7417"); port.setPrefWidth(75);
        var user = new TextField("admin"); user.setPromptText("Kullanıcı");
        var pass = new PasswordField(); pass.setPromptText("Parola");
        var submit = primary("Sunucuya bağlan", () -> {
            String p = port.getText().strip(), u = user.getText().strip(), key = pass.getText();
            pass.clear();
            connect(false, u+" @ 127.0.0.1:"+p, s -> s.connect(Integer.parseInt(p), u, key));
        });
        pass.setOnAction(e -> submit.fire());
        var host = label("127.0.0.1","muted"); host.setMinWidth(70);
        port.setMinWidth(61); user.setPrefWidth(108); pass.setPrefWidth(135);
        var hint = label("Çalışan yerel sunucu için kullanıcı bilgilerinizi girin.","muted");
        hint.setWrapText(true); hint.setMinHeight(42);
        var network = panel(label("02    SUNUCU","accent"),label("YekDB Server","title"),
                bar(host,port,user,pass),hint,submit);
        var cards = bar(disk,network);
        for (var card : List.of(disk,network)) {
            card.setPrefWidth(490); card.setMinWidth(390); HBox.setHgrow(card,Priority.ALWAYS);
        }
        var body = new VBox(22,label("Bağlantı aç","heading"),cards);
        body.setMaxSize(1050,400); body.setPadding(new Insets(26));
        root.setCenter(new StackPane(body));
        message("Bağlantı bekleniyor",false);
    }
    private interface Op { void run(AdminSession s) throws Exception; }

    private void connect(boolean disk,String name,Op op) {
        local = disk;
        connection = name;
        task(() -> {
            var candidate = new AdminSession();
            try {
                op.run(candidate);
                var snapshot = candidate.catalog();
                session = candidate;
                return snapshot;
            } catch (Exception ex) { candidate.close(); throw ex; }
        }, data -> {
            workspace();
            update(data);
            message(session.manual() ? "Eski sunucu sürümü. Otomatik listeleme için sunucuyu güncelleyin." :
                    "Veritabanına çift tıklayın. Tabloyu incelemek için bir kez, satırları görmek için iki kez tıklayın.",false);
        });
    }
    private void workspace() {
        var disconnect = button("Bağlantıyı kes", () -> { if (confirmClose()) disconnect(false); });
        var origin = label(connection,"muted"); origin.setMaxWidth(360); origin.setTooltip(new Tooltip(connection));
        root.setTop(header(origin,context,disconnect));
        var side = panel(bar(label("NESNELER","accent"),space(),button("Yenile",this::refresh)),
                filter,tree,button("+  Veritabanı oluştur",() -> ask("Yeni veritabanı",n -> execute("CREATE DATABASE "+n+";"))));
        if (session.manual()) {
            side.getChildren().addAll(button("Veritabanı aç",() -> ask("Veritabanı adı",this::use)),
                    button("Tablo aç",() -> ask("Tablo adı",this::preview)));
        }
        side.getChildren().add(button("+  Tablo taslağı",() -> ask("Yeni tablo",n ->
                template("CREATE TABLE "+n+" (\n    id INT,\n    ad STRING\n);"))));
        for (Node node:side.getChildren()) if (node instanceof Button b) b.setMaxWidth(Double.MAX_VALUE);
        VBox.setVgrow(tree,Priority.ALWAYS);
        side.setMinWidth(225);
        var tools = bar(label("SQL editörü","title"),space());
        var stats = bar(metric("Veritabanları", databases), metric("Tablolar", tables), metric("Sütunlar", columns));
        var detail = panel(bar(objectName,space(),sample),structure);
        VBox.setVgrow(structure,Priority.ALWAYS);
        VBox.setVgrow(detail,Priority.ALWAYS);
        var dashboard = new VBox(10,stats,detail);
        dashboard.setPadding(new Insets(10));
        overview.setContent(dashboard);
        if (!local) {
            var menu = new MenuButton("Sunucu");
            var reports = bar(label("Sunucu","accent"),space());
            for (String report : List.of("HEALTH","SESSIONS","LOCKS","SLOW QUERIES")) {
                String caption = switch (report) {
                    case "HEALTH" -> "Durum";
                    case "SESSIONS" -> "Oturumlar";
                    case "LOCKS" -> "Kilitler";
                    default -> "Yavaş sorgular";
                };
                reports.getChildren().add(button(caption,() -> execute("SHOW "+report)));
            }
            dashboard.getChildren().add(reports);
            for (String report:List.of("HEALTH","SESSIONS","TRANSACTIONS","LOCKS","SLOW QUERIES","BUFFER POOL","WAL")) {
                var item = new MenuItem(report); item.setOnAction(e -> execute("SHOW "+report));
                menu.getItems().add(item);
            }
            tools.getChildren().add(menu);
        }
        tools.getChildren().addAll(button("Temizle",editor::clear),primary("▶   Çalıştır    F5",this::run));
        var sql = panel(tools,editor,label("Ctrl + Enter   ·   Seçili SQL’i veya tek bir komutu çalıştırır.","muted"));
        VBox.setVgrow(editor,Priority.ALWAYS);
        resultSource.setMaxWidth(Double.MAX_VALUE);
        var results = panel(bar(label("Sonuçlar","title"),count,space(),export),resultSource,grid);
        VBox.setVgrow(grid,Priority.ALWAYS);
        var right = new SplitPane(sql,results); right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(.46);
        query.setContent(right);
        tabs.getSelectionModel().select(overview);
        tabs.setMinWidth(490);
        var split = new SplitPane(side,tabs); split.setDividerPositions(.26);
        root.setCenter(split);
        clearResults();
    }

    private static VBox metric(String caption, Label value) {
        var card = panel(label(caption,"muted"),value);
        card.setSpacing(3);
        card.setPrefWidth(180);
        HBox.setHgrow(card,Priority.ALWAYS);
        return card;
    }

    private void inspect(String table) {
        selectedTable = table;
        objectName.setText(table == null ? "Tablo yapısı" : catalog.selected()+"  /  "+table);
        objectName.setTooltip(new Tooltip(objectName.getText()));
        sample.setDisable(table == null);
        structure.getItems().clear();
        if (table != null) {
            structure.getItems().setAll(catalog.tables().get(table));
            structure.sort();
        }
        String hint = catalog.selected().isEmpty() ? "Soldan bir veritabanı açın veya yeni bir tane oluşturun."
                : catalog.tables().isEmpty() ? "Görünür tablo yok. Tablo taslağıyla başlayabilirsiniz."
                : table == null ? "Sütunları incelemek için soldan bir tablo seçin." : "Görünür sütun yok.";
        structure.setPlaceholder(label(hint,"muted"));
    }

    private void ask(String title,Consumer<String> action) {
        var dialog = new TextInputDialog();
        dialog.initOwner(stage); dialog.setTitle("YekDBAdmin"); dialog.setHeaderText(title);
        dialog.showAndWait().ifPresent(value -> {
            try { action.accept(AdminSession.id(value.strip())); }
            catch (IllegalArgumentException e) { message(e.getMessage(),true); }
        });
    }
    private boolean confirm(String prompt) {
        var alert = new Alert(Alert.AlertType.CONFIRMATION,prompt,ButtonType.YES,ButtonType.NO);
        alert.initOwner(stage); alert.setHeaderText("YekDBAdmin");
        return alert.showAndWait().orElse(ButtonType.NO)==ButtonType.YES;
    }
    private void template(String sql) {
        if (editor.getText().isBlank() || confirm("Editördeki metin değiştirilsin mi?")) {
            editor.setText(sql);
            tabs.getSelectionModel().select(query);
            editor.requestFocus();
        }
    }
    private void use(String name) { execute("USE DATABASE "+AdminSession.id(name)+";"); }
    private void preview(String table) {
        String sql = "SELECT * FROM "+AdminSession.id(table)+" LIMIT 100;";
        execute(sql);
    }
    private void activate() {
        var action = actions.get(tree.getSelectionModel().getSelectedItem());
        if (action!=null) {
            try { action.run(); } catch (IllegalArgumentException ex) { message(ex.getMessage(),true); }
        }
    }
    private void update(AdminSession.Catalog data) {
        if (catalog == null || !catalog.selected().equals(data.selected())) {
            selectedTable = null;
            filter.clear();
        }
        catalog = data;
        databases.setText(String.valueOf(data.databases().size()));
        tables.setText(String.valueOf(data.tables().size()));
        columns.setText(String.valueOf(data.tables().values().stream().mapToInt(List::size).sum()));
        inspect(selectedTable != null && data.tables().containsKey(selectedTable) ? selectedTable : null);
        context.setText("●   "+(data.selected().isEmpty()?"Bağlı":data.selected())+(data.transaction()?"   /   Açık işlem":""));
        rebuild();
    }
    private void rebuild() {
        if (catalog==null) return;
        actions.clear();
        objects.clear();
        String term = filter.getText().strip().toLowerCase(Locale.ROOT);
        var top = new TreeItem<String>("YEKDB");
        for (String db:catalog.databases()) {
            boolean active = db.equals(catalog.selected());
            boolean dbMatch = db.toLowerCase(Locale.ROOT).contains(term);
            if (!active && !dbMatch) continue;
            var branch = new TreeItem<>((active?"●  ":"○  ")+db);
            top.getChildren().add(branch);
            if (!active) { actions.put(branch,() -> use(db)); continue; }
            branch.setExpanded(true);
            catalog.tables().forEach((table,columns) -> {
                boolean direct = dbMatch || table.toLowerCase(Locale.ROOT).contains(term);
                if (!direct && columns.stream().noneMatch(c -> c.matches(term))) return;
                var item = new TreeItem<>("▦  "+table);
                branch.getChildren().add(item);
                actions.put(item,() -> preview(table));
                objects.put(item,table);
                item.setExpanded(!direct);
                for (ColumnInfo c : columns) {
                    if (!direct && !c.matches(term)) continue;
                    var child = new TreeItem<>(c.name()+"   ·   "+c.type());
                    objects.put(child,table);
                    item.getChildren().add(child);
                }
            });
        }
        if (!term.isEmpty()) {
            top.getChildren().removeIf(b -> b.getChildren().isEmpty()
                    && !b.getValue().toLowerCase(Locale.ROOT).contains(term));
        }
        tree.setRoot(top); top.setExpanded(true);
        if (top.getChildren().isEmpty()) top.getChildren().add(new TreeItem<>(!term.isEmpty()?"Eşleşme yok":session.manual()?"Adıyla açın":"Görünür veritabanı yok"));
    }
    private void refresh() { task(session::catalog,data -> { update(data); message("Nesneler yenilendi.",false); }); }
    private void run() {
        if (busy || session==null || tabs.getSelectionModel().getSelectedItem()!=query) return;
        String sql = (editor.getSelectedText().isBlank()?editor.getText():editor.getSelectedText()).strip();
        if (sql.isBlank()) { message("Önce bir SQL komutu yazın.",true); return; }
        if (sql.matches("(?is)^(DROP|DELETE|TRUNCATE|UPDATE|ALTER|RESTORE)\\b.*") &&
                !confirm("Bu komut verileri değiştirebilir. Çalıştırılsın mı?\n\n"+sql.substring(0,Math.min(300,sql.length())))) return;
        execute(sql);
    }
    private void clearResults() {
        resultSource.setText("");
        resultSource.setTooltip(null);
        grid.getItems().clear(); grid.getColumns().clear(); count.setText(""); export.setDisable(true);
    }
    private record Reply(AdminSession.Result result, AdminSession.Catalog data, String warning) {}
    private void execute(String sql) {
        if (busy) return;
        clearResults();
        boolean switching = sql.matches("(?is)USE\\s+DATABASE\\s+.*");
        if (!switching) tabs.getSelectionModel().select(query);
        long start = System.nanoTime();
        task(() -> {
            var result = session.execute(sql);
            try { return new Reply(result,session.catalog(),null); }
            catch (IOException | RuntimeException e) { return new Reply(result,null,e.getMessage()); }
        }, reply -> {
            if (reply.data()!=null) update(reply.data());
            if (switching) tabs.getSelectionModel().select(overview);
            var result = reply.result();
            String source = sql.matches("SELECT [*] FROM [A-Za-z0-9_]+ LIMIT 100;")
                    ? "Önizleme   ·   "+sql : sql.startsWith("SHOW ") ? "SHOW raporu" : "SQL editörü";
            resultSource.setText(source);
            resultSource.setTooltip(new Tooltip(source));
            for (int i=0;i<result.headers().size();i++) {
                int index=i;
                var col = new TableColumn<List<String>,String>(result.headers().get(i));
                col.setPrefWidth(150); col.setUserData(index);
                col.setCellValueFactory(v -> new ReadOnlyStringWrapper(Objects.toString(v.getValue().get(index),"NULL")));
                grid.getColumns().add(col);
            }
            grid.getItems().setAll(result.rows());
            export.setDisable(result.headers().isEmpty());
            count.setText(result.rows().size()+" satır   ·   "+(System.nanoTime()-start)/1_000_000+" ms");
            message((sql.startsWith("SELECT * FROM ") && sql.endsWith(" LIMIT 100;") ? sql+"   ·   ":"")+result.message()+(reply.warning()==null?"":"   Katalog yenilenemedi: "+reply.warning()),reply.warning()!=null);
        });
    }

    private void save() {
        var chooser = new FileChooser(); chooser.setInitialFileName("yekdb.csv");
        File file = chooser.showSaveDialog(stage);
        if (file==null) return;
        var columns = List.copyOf(grid.getColumns());
        var headers = columns.stream().map(c -> c.getText()).toList();
        var rows = List.copyOf(grid.getItems());
        var indices = columns.stream().map(c -> c.getUserData()).toList();
        task(() -> {
            try (var writer=Files.newBufferedWriter(file.toPath())) {
                writer.write('\ufeff'); csv(writer,headers);
                for (var row:rows) csv(writer,indices.stream().map(i -> row.get((int)i)).toList());
            }
            return file;
        }, f -> message("Kaydedildi   "+f,false));
    }
    private static void csv(Writer w,List<String> row) throws IOException {
        var line = new StringJoiner(",");
        for (String cell:row) {
            String value = Objects.toString(cell,"");
            if (value.matches("(?s)^[=+@\\-\\t\\r].*") && !value.matches("-\\d+(\\.\\d+)?")) value="'"+value;
            line.add("\""+value.replace("\"","\"\"")+"\"");
        }
        w.write(line+"\r\n");
    }
    private <T> void task(Callable<T> job, Consumer<T> ok) {
        if (busy) return;
        busy=true; root.setDisable(true); message("İşlem sürüyor…",false);
        worker.submit(() -> {
            try {
                T value=job.call();
                Platform.runLater(() -> { busy=false; root.setDisable(false); ok.accept(value); });
            } catch (Exception | LinkageError e) {
                Platform.runLater(() -> {
                    busy=false; root.setDisable(false);
                    if (session==null) local=false;
                    message(Objects.toString(e.getMessage(),e.toString()),true);
                });
            }
        });
    }
    private void message(String text,boolean error) {
        status.setText(text); status.setTooltip(new Tooltip(text));
        status.setStyle(error?"-fx-text-fill: #ff989e;":"");
    }
    private boolean confirmClose() {
        return session==null || (editor.getText().isBlank() && !catalog.transaction()) ||
            confirm("Editör içeriği silinecek ve varsa açık işlem geri alınacak. Bağlantı kapatılsın mı?");
    }
    private void disconnect(boolean exit) {
        task(() -> { session.close(); return true; },done -> {
            structure.getItems().clear();
            tree.setRoot(null);
            objects.clear();
            actions.clear();
            session=null; local=false; catalog=null; editor.clear(); filter.clear(); clearResults();
            if (exit) finish(); else login();
        });
    }
    private void finish() { worker.shutdown(); current=null; stage.hide(); }
}
