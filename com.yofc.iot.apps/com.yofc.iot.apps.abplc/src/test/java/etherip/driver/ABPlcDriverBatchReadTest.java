package etherip.driver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import etherip.EtherNetIP;
import etherip.data.CipException;
import etherip.types.CIPData;
import etherip.types.CIPData.Type;
import etherip.util.CodedcException;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.kura.channel.ChannelFlag;
import org.eclipse.kura.channel.ChannelRecord;
import org.eclipse.kura.driver.Driver.ConnectionException;
import org.eclipse.kura.type.DataType;
import org.junit.jupiter.api.Test;

class ABPlcDriverBatchReadTest {

  @Test
  void cipServiceFailureKeepsResultsAndErrorFlagsPerChannel() throws Exception {
    var client = new TestClient(new CipException(0x05, 0));
    var driver = driver(client);
    var first = read("first", "First");
    var missing = read("missing", "Missing");
    var last = read("last", "Last");

    driver.read(List.of(first, missing, last));

    assertEquals(ChannelFlag.SUCCESS, first.getChannelStatus().getChannelFlag());
    assertEquals(20801L, first.getValue().getValue());
    assertEquals(ChannelFlag.FAILURE, missing.getChannelStatus().getChannelFlag());
    assertEquals(ChannelFlag.SUCCESS, last.getChannelStatus().getChannelFlag());
    assertEquals(20802L, last.getValue().getValue());
    assertEquals(List.of("First", "Missing", "Last"), client.singleReads);
    assertEquals(1, client.batchReads);
  }

  @Test
  void transportFailureDoesNotFallBackToMoreRequests() {
    assertConnectionFailure(new IOException("connection lost"));
  }

  @Test
  void malformedProtocolDoesNotFallBackToMoreRequests() {
    assertConnectionFailure(new CodedcException("invalid reply envelope"));
  }

  private static void assertConnectionFailure(Exception failure) {
    var client = new TestClient(failure);
    var driver = driver(client);
    var record = read("first", "First");

    assertThrows(ConnectionException.class, () -> driver.read(List.of(record)));

    assertEquals(ChannelFlag.FAILURE, record.getChannelStatus().getChannelFlag());
    assertEquals(List.of(), client.singleReads);
    assertEquals(1, client.batchReads);
  }

  private static ChannelRecord read(String name, String tag) {
    var record = ChannelRecord.createReadRecord(name, DataType.LONG, null);
    record.setChannelConfig(Map.of(ABPlcChannelDescriptor.DATA_TAG_NAME_ID, tag));
    return record;
  }

  private static ABPlcDriver driver(TestClient client) {
    var result = new ABPlcDriver() {
      @Override
      protected ABPlcClientState createClientState(Config options) {
        return new ABPlcClientState(options, client);
      }
    };
    var values = Map.<String, Object>of(
        "hostIp", "localhost", "port", 44818, "slot", 0, "timeout", 2000,
        "readSingle", false, "writeSingle", false, "maxRequestItems", 30);
    var options = (ABPlcDriver.Config) Proxy.newProxyInstance(
        ABPlcDriver.Config.class.getClassLoader(), new Class<?>[] {ABPlcDriver.Config.class},
        (proxy, method, args) -> method.getName().equals("annotationType")
            ? ABPlcDriver.Config.class : values.get(method.getName()));
    result.activate(options);
    return result;
  }

  private static final class TestClient extends EtherNetIP {
    private final Exception batchFailure;
    private boolean connected;
    private int batchReads;
    private final List<String> singleReads = new ArrayList<>();

    TestClient(Exception batchFailure) {
      super("localhost", 0, 44818);
      this.batchFailure = batchFailure;
    }

    @Override
    public boolean isConnected() { return this.connected; }

    @Override
    public void connectTcp() { this.connected = true; }

    @Override
    public void setTimeoutMs(long timeoutMs) { }

    @Override
    public void close() { this.connected = false; }

    @Override
    public CIPData[] readTags(int maxRequests, String... tags) throws Exception {
      this.batchReads++;
      throw this.batchFailure;
    }

    @Override
    public CIPData readTag(String tag) throws Exception {
      this.singleReads.add(tag);
      if (tag.equals("Missing")) { throw new CipException(0x05, 0); }
      var value = new CIPData(Type.DINT);
      value.set(0, tag.equals("First") ? 20801 : 20802);
      return value;
    }
  }
}
