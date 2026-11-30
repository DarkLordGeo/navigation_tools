import com.graphhopper.GraphHopperConfig;
import com.graphhopper.config.CHProfile;
import com.graphhopper.config.Profile;
import com.graphhopper.reader.osm.GraphHopperOSM;

import java.io.File;
import java.util.Arrays;

/** Usage: BuildGraph <region.osm.pbf> <out-dir> [elevation-cache-dir]. Profiles must match app RoutingEngine. */
public class BuildGraph {
    public static void main(String[] args) {
        GraphHopperConfig config = new GraphHopperConfig()
                .putObject("datareader.file", new File(args[0]).getAbsolutePath())
                .putObject("graph.location", new File(args[1]).getAbsolutePath())
                .putObject("graph.flag_encoders", "car,foot")
                .putObject("graph.dataaccess", "RAM_STORE")
                .setProfiles(Arrays.asList(
                        new Profile("car").setVehicle("car").setWeighting("fastest"),
                        new Profile("foot").setVehicle("foot").setWeighting("fastest")))
                .setCHProfiles(Arrays.asList(new CHProfile("car"), new CHProfile("foot")));
        if (args.length > 2) {
            config.putObject("graph.elevation.provider", "cgiar")
                  .putObject("graph.elevation.cache_dir", new File(args[2]).getAbsolutePath())
                  .putObject("graph.elevation.dataaccess", "RAM_STORE");
        }
        GraphHopperOSM hopper = new GraphHopperOSM();
        hopper.init(config);
        hopper.setStoreOnFlush(true);
        long started = System.currentTimeMillis();
        hopper.importOrLoad();
        System.out.println("graph built in " + (System.currentTimeMillis() - started) + " ms, nodes="
                + hopper.getGraphHopperStorage().getNodes() + ", elevation=" + hopper.hasElevation());
        hopper.close();
    }
}
