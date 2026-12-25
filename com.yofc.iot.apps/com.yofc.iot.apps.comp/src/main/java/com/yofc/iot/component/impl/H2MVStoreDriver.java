package com.yofc.iot.component.impl;

import static java.util.Objects.requireNonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.kura.KuraErrorCode;
import org.eclipse.kura.KuraException;
import org.eclipse.kura.channel.ChannelFlag;
import org.eclipse.kura.channel.ChannelRecord;
import org.eclipse.kura.channel.ChannelStatus;
import org.eclipse.kura.channel.listener.ChannelListener;
import org.eclipse.kura.configuration.ConfigurableComponent;
import org.eclipse.kura.driver.ChannelDescriptor;
import org.eclipse.kura.driver.Driver;
import org.eclipse.kura.driver.PreparedRead;
import org.eclipse.kura.system.SystemService;
import org.eclipse.kura.type.DataType;
import org.eclipse.kura.type.TypedValue;
import org.eclipse.kura.type.TypedValues;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.yofc.iot.component.api.H2MVStoreChannelDescriptor;
import com.yofc.iot.component.impl.H2MVStoreDriver.Config;
import com.yofc.vertx.osgi.api.Utils;

@Designate(ocd = Config.class, factory = true)
@Component(immediate = true, enabled = true, configurationPolicy = ConfigurationPolicy.REQUIRE, property = {
        "service.pid=com.yofc.iot.driver.H2MVStoreDriver" })
public class H2MVStoreDriver implements Driver, ConfigurableComponent {

    private static final Logger logger = LoggerFactory.getLogger(H2MVStoreDriver.class);
    private static final String DEFAULT_FILE = "${kura.data}/tagdata";
    private static final Path LEGACY_FILE = Path.of("/var/kura/tagdata");

    @Reference
    private SystemService systemService;

    private final AtomicReference<Config> options = new AtomicReference<>();
    private H2MVStoreDriverState state = new H2MVStoreDriverState(null, null);

    private static TypedValue<?> map(final Object value, final DataType targetType) throws Exception {
        switch (targetType) {
        case LONG:
            return TypedValues.newLongValue(((Number) (value == null ? 0 : value)).longValue());
        case FLOAT:
            return TypedValues.newFloatValue(((Number) (value == null ? 0 : value)).floatValue());
        case DOUBLE:
            return TypedValues.newDoubleValue(((Number) (value == null ? 0 : value)).doubleValue());
        case INTEGER:
            return TypedValues.newIntegerValue(((Number) (value == null ? 0 : value)).intValue());
        case BOOLEAN: {
            if (value instanceof Number) {
                return TypedValues.newBooleanValue(((Number) (value == null ? 0 : value)).intValue() > 0);
            } else if (value instanceof Boolean) {
                return TypedValues.newBooleanValue((Boolean) (value == null ? false : value));
            } else {
                return TypedValues.newBooleanValue(Boolean.parseBoolean(value == null ? "" : (String) value));
            }
        }
        case STRING:
            return TypedValues.newStringValue(value == null ? "" : (String) value);
        case BYTE_ARRAY:
            return TypedValues.newByteArrayValue((byte[]) (value == null ? (new byte[] {}) : value));
        default:
            throw new IllegalArgumentException();
        }
    }

    static Path resolveFile(String configured, String dataDirectory, Path legacyFile) throws IOException {
        String file = configured == null ? "" : configured.strip();
        if (!file.isEmpty() && !file.equals(configured)) {
            // Older drivers treated surrounding whitespace as part of the file name.
            // Only discard it when the literal file is known to be absent.
            Path literal = Path.of(configured);
            if (!Files.notExists(literal, LinkOption.NOFOLLOW_LINKS)) {
                return literal.toRealPath();
            }
        }
        if (!file.isEmpty() && !DEFAULT_FILE.equals(file)) {
            if (!legacyFile.toString().equals(file)) {
                return Path.of(file);
            }
            // Old snapshots contain the absolute default. Only a confirmed absence permits a new store.
            if (!Files.notExists(legacyFile, LinkOption.NOFOLLOW_LINKS)) {
                return legacyFile.toRealPath();
            }
        }
        if (dataDirectory == null || dataDirectory.isBlank()) {
            throw new IOException("Kura data directory is not configured");
        }
        return Path.of(dataDirectory).resolve("tagdata");
    }

    private MVStore openStore(final Config config) throws IOException {
        Path file = resolveFile(config.file(), this.systemService.getKuraDataDirectory(), LEGACY_FILE);
        if (file.getParent() != null && !Files.isDirectory(file.getParent())) {
            Files.createDirectories(file.getParent());
        }
        return MVStore.open(file.toString());
    }

    @Activate
    protected synchronized void activate(final Config properties) {
        logger.info("Activating H2MVStoreDriver...");
        extractProperties(properties);
        logger.info("Activating H2MVStoreDriver... Done");
    }

    private void extractProperties(final Config properties) {
        requireNonNull(properties, "Properties cannot be null");
        this.options.set(properties);
    }

    @Modified
    public synchronized void updated(final Config properties) {
        logger.info("Updating H2MVStoreDriver ...");

        extractProperties(properties);

        try {
            disconnect();
            connect();
        } catch (ConnectionException e) {
            logger.warn("Unable to reconnect H2MVStoreDriver after configuration update", e);
            return;
        }

        logger.info("Updating H2MVStoreDriver ... Done");
    }

    @Deactivate
    public synchronized void deactivate() {
        logger.debug("Deactivating H2MVStoreDriver ...");
        try {
            disconnect();
        } catch (final ConnectionException e) {
            logger.error("Error while disconnecting...", e);
        }
        logger.debug("Deactivating H2MVStoreDriver .....Done");
    }

    @Override
    public void connect() throws ConnectionException {
        try {
            final Config currentOptions = this.options.get();

            if (this.state.options != currentOptions) {
                logger.info("configuration changed, disconnecting...");
                disconnect();
                MVStore store = openStore(currentOptions);
                try {
                    store.setVersionsToKeep(0);
                    MVMap<String, Object> map = store.openMap(currentOptions.data());
                    this.state = new H2MVStoreDriverState(currentOptions, map);
                } catch (RuntimeException e) {
                    store.closeImmediately();
                    throw e;
                }
                logger.info("H2MVStoreDriver connected");
            }

        } catch (Exception e) {
            throw new ConnectionException("Connection failed, unexpected exception", e);
        }
    }

    @Override
    public void disconnect() throws ConnectionException {
        if (this.state.client != null && !this.state.client.getStore().isClosed()) {
            logger.debug("Disconnecting from H2MVStoreDriver...");
            try {
                this.state.client.getStore().close();
                this.state = new H2MVStoreDriverState(null, null);

            } catch (Exception e) {
                throw new ConnectionException(e);
            }
            logger.debug("Disconnecting from H2MVStoreDriver ... Done");
        }
    }

    @Override
    public ChannelDescriptor getChannelDescriptor() {
        return new H2MVStoreChannelDescriptor();
    }

    @Override
    public void read(List<ChannelRecord> records) throws ConnectionException {
        if (this.state.client == null || this.state.client.getStore().isClosed()) {
            connect();
        }
        records.stream().forEach(Utils.consumerWrapper(channelRecord -> {
            String tagName = null;
            try {
                tagName = channelRecord.getChannelConfig().get(H2MVStoreChannelDescriptor.DATA_TAG_NAME_ID).toString();
            } catch (Exception e) {
                channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, e.getMessage(), e));
                channelRecord.setTimestamp(System.currentTimeMillis());
                return;
            }
            if (tagName == null) {
                channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, "H2MVStore Tag is null",
                        new KuraException(KuraErrorCode.CONFIGURATION_ERROR)));
                channelRecord.setTimestamp(System.currentTimeMillis());
            } else {
                try {
                    Object value = null;
                    if (H2MVStoreDriver.this.state.client.containsKey(tagName)) {
                        value = H2MVStoreDriver.this.state.client.get(tagName);
                    }
                    channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.SUCCESS));
                    channelRecord.setTimestamp(System.currentTimeMillis());
                    channelRecord.setValue(map(value, channelRecord.getValueType()));
                } catch (Exception e) {
                    channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, e.getMessage(), e));
                    channelRecord.setTimestamp(System.currentTimeMillis());
                }
            }
        }));
    }

    @Override
    public void write(List<ChannelRecord> records) throws ConnectionException {
        if (this.state.client == null || this.state.client.getStore().isClosed()) {
            connect();
        }
        records.stream().forEach(Utils.consumerWrapper(channelRecord -> {
            String tagName = null;
            try {
                tagName = channelRecord.getChannelConfig().get(H2MVStoreChannelDescriptor.DATA_TAG_NAME_ID).toString();
            } catch (Exception e) {
                channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, e.getMessage(), e));
                channelRecord.setTimestamp(System.currentTimeMillis());
                return;
            }
            if (tagName == null) {
                channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, "H2MVStore Tag is null",
                        new KuraException(KuraErrorCode.CONFIGURATION_ERROR)));
                channelRecord.setTimestamp(System.currentTimeMillis());
            } else {
                try {
                    Object data = channelRecord.getValue().getValue();
                    H2MVStoreDriver.this.state.client.put(tagName, data);
                    channelRecord.setTimestamp(System.currentTimeMillis());
                    channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.SUCCESS));
                    H2MVStoreDriver.this.state.client.getStore().commit();
                } catch (Exception e) {
                    this.state.client.getStore().rollback();
                    channelRecord.setTimestamp(System.currentTimeMillis());
                    channelRecord.setChannelStatus(new ChannelStatus(ChannelFlag.FAILURE, e.getMessage(), e));
                }
            }
        }));
    }

    @Override
    public void registerChannelListener(Map<String, Object> channelConfig, ChannelListener listener)
            throws ConnectionException {
        logger.info("{}", channelConfig);
    }

    @Override
    public void unregisterChannelListener(ChannelListener listener) throws ConnectionException {
        logger.info("{}", listener);
    }

    @Override
    public PreparedRead prepareRead(List<ChannelRecord> records) {
        return new H2MVStorePreparedRead(records);
    }

    @ObjectClassDefinition(id = "com.yofc.iot.component.impl.H2MVStoreDriver", name = "%name", description = "%description", localization = "OSGI-INF/l10n/com.yofc.iot.component.impl.H2MVStoreDriverCfg")
    @interface Config {

        @AttributeDefinition(name = "%file", description = "%fileDesc", required = false)
        String file() default DEFAULT_FILE;

        @AttributeDefinition(name = "%data", description = "%dataDesc")
        String data() default "data";
    }

    static final class H2MVStoreDriverState {

        private final MVMap<String, Object> client;
        private final Config options;

        public H2MVStoreDriverState(final Config options, final MVMap<String, Object> client) {
            this.options = options;
            this.client = client;
        }
    }

    private class H2MVStorePreparedRead implements PreparedRead {

        private final List<ChannelRecord> channelRecords;

        public H2MVStorePreparedRead(final List<ChannelRecord> records) {
            this.channelRecords = records;
        }

        @Override
        public List<ChannelRecord> execute() throws ConnectionException {
            try {
                H2MVStoreDriver.this.read(this.channelRecords);
                return Collections.unmodifiableList(this.channelRecords);
            } catch (Exception e) {
                throw new ConnectionException(e);
            }
        }

        @Override
        public List<ChannelRecord> getChannelRecords() {
            return Collections.unmodifiableList(this.channelRecords);
        }

        @Override
        public void close() {
            // no need
        }
    }
}
