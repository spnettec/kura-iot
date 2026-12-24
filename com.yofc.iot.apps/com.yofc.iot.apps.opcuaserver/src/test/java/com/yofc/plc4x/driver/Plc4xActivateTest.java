package com.yofc.plc4x.driver;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.util.Enumeration;
import java.util.ServiceConfigurationError;

import org.apache.plc4x.java.api.PlcDriver;
import org.apache.plc4x.java.spi.transports.api.Transport;
import org.junit.jupiter.api.Test;

class Plc4xActivateTest {

    @Test
    void discoverDriversAndTransportsFromTheSameRevision() {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        class BundleLoader extends ClassLoader {
            boolean transportLookup;

            BundleLoader() {
                super(Plc4xActivate.class.getClassLoader());
            }

            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                if (name.equals("META-INF/services/" + Transport.class.getName())) {
                    this.transportLookup = true;
                }
                return super.getResources(name);
            }
        }

        var loader = new BundleLoader();
        var manager = Plc4xActivate.createDriverManager(loader);
        assertSame(original, Thread.currentThread().getContextClassLoader());
        assertTrue(manager.getProtocolCodes().contains("s7"));
        assertTrue(loader.transportLookup, "A driver used the caller's class loader for its transport");
    }

    @Test
    void restoreDeploymentThreadAfterFailedDiscovery() {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        var broken = new ClassLoader(Plc4xActivate.class.getClassLoader()) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                if (name.equals("META-INF/services/" + PlcDriver.class.getName())) {
                    assertSame(this, Thread.currentThread().getContextClassLoader());
                    throw new IOException("Missing provider descriptor");
                }
                return super.getResources(name);
            }
        };
        assertThrows(ServiceConfigurationError.class, () -> Plc4xActivate.createDriverManager(broken));
        assertSame(original, Thread.currentThread().getContextClassLoader());
    }
}
