package neqsim.process.processmodel.dexpi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** Guards the source identities used by the compression layout pilot. */
class CompressionPilotTopologyTest {
  @Test
  void preservesCompressionTrainPortsAndLines() throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    try (InputStream input = getClass().getResourceAsStream("/dexpi/pilot6627/compression-A.xml")) {
      assertNotNull(input);
      Document source = factory.newDocumentBuilder().parse(input);
      DexpiTopologyResolver.ResolvedTopology topology = DexpiTopologyResolver.resolve(source);
      assertFalse(topology.hasCycle());
      assertEquals(List.of("eq1", "eq2", "eq3"), topology.getOrderedEquipmentIds());
      assertEquals(List.of("V-101", "K-101", "E-101"), topology.getOrderedEquipmentIds().stream()
          .map(id -> topology.getEquipmentElements().get(id).getAttribute("TagName")).collect(Collectors.toList()));
      assertEquals(7, topology.getNozzleToEquipment().size());
      assertEquals("eq1", topology.getNozzleToEquipment().get("vFeed"));
      assertEquals("eq1", topology.getNozzleToEquipment().get("vLiquid"));
      assertEquals("eq3", topology.getNozzleToEquipment().get("eProduct"));
      assertEquals(2, topology.getEdges().size());
      assertEquals(Set.of("L-101:eq1:vGas:eq2:kIn", "L-102:eq2:kOut:eq3:eIn"),
          topology.getEdges().stream()
              .map(edge -> String.join(":", edge.getPipingSegmentId(), edge.getSourceEquipmentId(),
                  edge.getSourceNozzleId(), edge.getTargetEquipmentId(), edge.getTargetNozzleId()))
              .collect(Collectors.toSet()));
    }
  }
}
