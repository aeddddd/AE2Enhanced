package com.github.aeddddd.ae2enhanced.storage.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.aeddddd.ae2enhanced.storage.Descriptor;
import com.github.aeddddd.ae2enhanced.storage.EnergyDescriptor;
import com.github.aeddddd.ae2enhanced.storage.ManaDescriptor;
import com.github.aeddddd.ae2enhanced.storage.StorageSection;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

class ExternalStorageAdapterSectionTest {

    @Test
    void energyAndManaDescriptorsMapToTheirOwnSections() {
        assertThat(adapter(EnergyDescriptor.INSTANCE).getStorageSection()).isEqualTo(StorageSection.ENERGY);
        assertThat(adapter(ManaDescriptor.INSTANCE).getStorageSection()).isEqualTo(StorageSection.MANA);
    }

    @Test
    void unsupportedDescriptorIsRejectedInsteadOfFallingBackToEnergy() {
        Descriptor unsupported = () -> new NBTTagCompound();

        assertThatThrownBy(() -> adapter(unsupported).getStorageSection())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Unsupported external storage descriptor");
    }

    private static <D extends Descriptor> ExternalStorageAdapter<D> adapter(D descriptor) {
        return new ExternalStorageAdapter<>(null, null, "test", descriptor);
    }
}
