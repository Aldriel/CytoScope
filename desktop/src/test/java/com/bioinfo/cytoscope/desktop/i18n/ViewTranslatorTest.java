package com.bioinfo.cytoscope.desktop.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.bioinfo.cytoscope.desktop.FxThread;

import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Locale;

class ViewTranslatorTest {

    @BeforeAll
    static void startJavaFx() {
        FxThread.start();
    }

    @Test
    void translatesNestedControlsAndLeavesUnknownTexts() {
        FxThread.run(
                () -> {
                    I18n i18n = new I18n(Locale.ENGLISH);
                    ViewTranslator translator = new ViewTranslator(i18n);

                    Label keyed = new Label("menu.file");
                    Label unknown = new Label("Trastuzumab");
                    TextField prompt = new TextField();
                    prompt.setPromptText("menu.file");
                    Label tipped = new Label("?");
                    tipped.setTooltip(new Tooltip("menu.file"));

                    TableColumn<String, String> child = new TableColumn<>("column.events");
                    TableColumn<String, String> parent = new TableColumn<>("column.tube");
                    parent.getColumns().add(child);
                    TableView<String> table = new TableView<>();
                    table.getColumns().add(parent);
                    table.setPlaceholder(new Label("menu.file"));

                    ListView<String> list = new ListView<>();
                    list.setPlaceholder(new Label("menu.file"));

                    Tab tab = new Tab("menu.file", new Label("menu.file"));
                    tab.setTooltip(new Tooltip("menu.file"));
                    TabPane tabs = new TabPane(tab);
                    TitledPane titled = new TitledPane("menu.file", new Label("menu.file"));
                    ScrollPane scroll = new ScrollPane(new Label("menu.file"));
                    SplitPane split = new SplitPane(new Label("menu.file"));

                    VBox root =
                            new VBox(
                                    keyed,
                                    unknown,
                                    prompt,
                                    tipped,
                                    table,
                                    list,
                                    tabs,
                                    titled,
                                    scroll,
                                    split);
                    translator.translate(root);
                    translator.translate((javafx.scene.Node) null);

                    MenuItem item = new MenuItem("menu.file");
                    Menu menu = new Menu("menu.file", null, item);
                    translator.translate(new MenuBar(menu));

                    assertEquals("File", keyed.getText());
                    assertEquals("Trastuzumab", unknown.getText());
                    i18n.setLocale(Locale.FRENCH);
                    assertEquals("Fichier", keyed.getText());
                    assertEquals("Fichier", prompt.getPromptText());
                    assertNull(unknown.getTooltip());
                });
    }
}
