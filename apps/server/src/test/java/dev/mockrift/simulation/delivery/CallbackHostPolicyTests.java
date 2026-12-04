package dev.mockrift.simulation.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class CallbackHostPolicyTests {

  @Test
  void defaultsToDenyingEverything() {
    CallbackHostPolicy policy = new CallbackHostPolicy("");
    assertThat(policy.isHostAllowed("localhost")).isFalse();
    assertThat(policy.isHostAllowed("127.0.0.1")).isFalse();
    assertThat(policy.isHostAllowed("example.com")).isFalse();
    assertThat(policy.isHostAllowed(null)).isFalse();
  }

  @Test
  void matchesExactNamesCaseInsensitivelyAndTrimsEntries() {
    CallbackHostPolicy policy = new CallbackHostPolicy(" Receiver.Test , localhost ,,");
    assertThat(policy.isHostAllowed("receiver.test")).isTrue();
    assertThat(policy.isHostAllowed("RECEIVER.TEST")).isTrue();
    assertThat(policy.isHostAllowed("localhost")).isTrue();
    assertThat(policy.isHostAllowed("evil.receiver.test")).isFalse();
    assertThat(policy.isHostAllowed("receiver.test.evil.com")).isFalse();
  }

  @Test
  void ipv6LiteralsMatchInAnyNotation() {
    CallbackHostPolicy policy = new CallbackHostPolicy("::1");
    assertThat(policy.isHostAllowed("::1")).isTrue();
    assertThat(policy.isHostAllowed("[::1]")).isTrue();
    assertThat(policy.isHostAllowed("0:0:0:0:0:0:0:1")).isTrue();
    assertThat(policy.isHostAllowed("127.0.0.1")).isFalse();
  }

  @Test
  void forbidsLinkLocalMetadataUnspecifiedAndMulticastButNotLoopbackOrPrivate() throws Exception {
    for (String a : new String[] {"169.254.169.254", "169.254.0.1", "fe80::1", "0.0.0.0", "::", "224.0.0.1", "ff02::1"}) {
      assertThat(CallbackHostPolicy.isForbiddenAddress(InetAddress.getByName(a))).as(a).isTrue();
    }
    for (String a : new String[] {"127.0.0.1", "::1", "10.0.0.5", "192.168.1.10", "93.184.216.34"}) {
      assertThat(CallbackHostPolicy.isForbiddenAddress(InetAddress.getByName(a))).as(a).isFalse();
    }
  }

  @Test
  void ipv4MappedMetadataAndUnspecifiedAddressesAreForbidden() throws Exception {
    for (String a : new String[] {"::ffff:169.254.169.254", "::ffff:0.0.0.0", "0:0:0:0:0:ffff:a9fe:a9fe"}) {
      assertThat(CallbackHostPolicy.isForbiddenAddress(InetAddress.getByName(a))).as(a).isTrue();
    }
  }

  @Test
  void bracketedAndMixedCaseHostsNormalizeToTheSameAllowlistEntry() {
    CallbackHostPolicy policy = new CallbackHostPolicy("[::1], [FE80::ABCD]");
    assertThat(CallbackHostPolicy.normalize("[::1]")).isEqualTo(CallbackHostPolicy.normalize("::1"));
    assertThat(policy.isHostAllowed("::1")).isTrue();
    assertThat(policy.isHostAllowed("[::1]")).isTrue();
    assertThat(policy.isHostAllowed("[fe80::abcd]")).isTrue();
    assertThat(policy.isHostAllowed("FE80::ABCD")).isTrue();
    assertThat(policy.isHostAllowed("::2")).isFalse();
  }

  @Test
  void loopbackIsNotForbiddenButNeedsAnExplicitAllowlistEntry() throws Exception {
    assertThat(CallbackHostPolicy.isForbiddenAddress(InetAddress.getByName("::1"))).isFalse();
    assertThat(new CallbackHostPolicy("").isHostAllowed("::1")).isFalse();
    assertThat(new CallbackHostPolicy("::1").isHostAllowed("[::1]")).isTrue();
  }
}
