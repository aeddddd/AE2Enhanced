package client.gui;

import static guiapi.GuiCatalog.GUI_TEST;

public class GuiClientEndpoint {
    Object getClient(int ID) {
        if (ID == GUI_TEST) {
            return new GuiBad();
        }
        return null;
    }
}
