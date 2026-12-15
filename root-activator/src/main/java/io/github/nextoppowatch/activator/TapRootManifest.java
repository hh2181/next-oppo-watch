package io.github.nextoppowatch.activator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Pinned SHA-256 digests for all audited OWW211 A.142 activator assets. */
public final class TapRootManifest {
    public static final String NATIVE_SHA =
            "1a0c07dbfd30ac05c1ce4b75fbb1e4850f089cf5458770dc75633622dc79983a";
    public static final String CLEAN_LIBLOG_SHA =
            "5571428d6e2999b627bb25d4db9637a391598e366b535ac19e151193995168ec";
    public static final String M_IMG_SHA =
            "3328b85af32a329efef8085ad2d1d99a43ce7282b910791a8ef94f9a5bdfc1ef";
    public static final String M_IMG_GZ_SHA =
            "768329903632b927621820031d957d154f6a9d84791c08515db30941563218ec";
    public static final String R_SH_SHA =
            "e14dd850f0e63ce2ee253ed1b93eda06061b57ce6ad5dca6c74f90395c41a589";
    public static final String ROOT_INIT_SHA =
            "a659a88f9e2152081dc8991e9f043b6d689f2bf57d69aa5d1a47049343c62c79";
    public static final String APP_COMPAT_SHA =
            "37529ec8861811ef1df62914b6cdc593865a597ff40a452c6de90d22094c2f5e";

    public static final Map<String, String> BLOCKS;

    static {
        Map<String, String> blocks = new LinkedHashMap<>();
        blocks.put("h1", "b4d3318c36a94e698c2b7943ddcf0790f5c6b5b5fc39049dcd3cb95bf2d89fe4");
        blocks.put("h3", "9daa7b2f489e19a9e6992a5bc1bdbef0fe63334a9b0c281f1fc6a1270f519f15");
        blocks.put("p00", "61f7188e64d2adb7da35b7594203b3c5bed12f7fd252d0779be44b8cde0b5e3e");
        blocks.put("p01", "b29d181c90372bfb294a17b1ca3d88e6d72aaa97ce67890bc8d1f00343c7f444");
        blocks.put("p02", "5448428ebfb43ac626ad8f62d5a2f56fbfb509a05061ad1dc69135b6d52fdbc1");
        blocks.put("p03", "c9a8a3b744ecdc8570dadc3cd5ca85ddc843fe0603b1f679d34fe952560707f6");
        blocks.put("p04", "ba2c2d63e5a102fe14a8fdaad84e9be07dcbdd1a928a9a49581aad265fec4c24");
        blocks.put("p05", "aa321c0737fc6054dc297c800a0031e2128886d61ce73675d1f0395a17f10279");
        blocks.put("p06", "83f8bfa1acca85c7f34411e8c41d6193c43bf125844979649a20811328709b3f");
        blocks.put("p07", "6f2d56d47d747ca7484b49b052ca43f325011842a21ad35b85b324a28032abeb");
        blocks.put("p08", "4cfae848e9a345b698178c92537e6c771e3e9482ff1171ea4faf77495161b546");
        blocks.put("p09", "f2d143e8d26dd2f032ee9c2a8a282a7c2f1d37a15e8d8b6f43acbd93b3ed675d");
        blocks.put("p10", "858ebbdfd78e5901b7a86421ccb56ad7d002a757d7d7ff56d294a250bd9cebb4");
        blocks.put("p11", "a94c415d94e413b146e3907ddfccfdc6e0c8a863e598a2c8655ffa16bfde260d");
        blocks.put("p12", "fbd222eeb18dcc01aa65c16b7bb8909d90b77e79d1ea75e47e7900ae6e4a1605");
        blocks.put("p13", "f8deac67b19c446e0f556479fce37a5e5d655570772a5daaaf1cb50478a49c87");
        blocks.put("p14", "1cd958eb3cbf4c5d8f46ac566778f89b277df2be608ee3e975666fd5d6d43849");
        blocks.put("p15", "d944c8e7c7b3e002d36e186ed9a7fba707a842489d0ee2cfe92c3a89e23bfec2");
        blocks.put("p16", "2625c9deaa383d9a2a0392398cfa95e7cc02060fe3b3809e3f8018e97b8806e3");
        blocks.put("p17", "81863bd9fb2a99d5ceed07fcae939171d6ef9cf20ec7b419b9766141c5f36bfc");
        blocks.put("p18", "e2efe8c9878a5c52cd1337e19aaa9cd344df1ee443258529f996756b295cc723");
        blocks.put("p19", "04c3c44e32afe84384cc81bac346bbe3c817d716f7e3245b412d6d101bce30a6");
        blocks.put("p20", "401b7ff08e807ca1ccf0b906a34a6ac7ef726819e1a6abcad13666146916c02c");
        blocks.put("p21", "c472ce345a3a7c1f76b9106750d43aabec61c318f4b4f8fd48b1902f33456037");
        blocks.put("p22", "a8cef0eb7ef6eccf003fb5ec56a31f06a2377ecf904b3f3aa25bd4edc71d1d8e");
        blocks.put("p23", "ec51d3d80ab58b2ee0f96082868d771d9472ba761e0dcf835fed38814c2bd52e");
        blocks.put("p24", "3bd6dc9a2fc3e45f3c571b1c3ea0a9a0792a8c01ae307dea0675a572ca471257");
        blocks.put("p25", "b45960d71194f37816efe73d814df6583ade23c0a562a99d340b0e6d9be2bd9c");
        blocks.put("p26", "0a30e40cac6ae5e29dc2baa505a01a77d20a8895cb0e8ec0f50f361c68be7907");
        blocks.put("p27", "f58811333046616f1801f8ca079535e3fdd7c34b4aaae4ca0ddc68b8684c7c4c");
        blocks.put("s00", "1067e3a3d4d51376f1f0fcf5f2449a4ccb2246649c19a42ae3bec38b7cae0d4e");
        blocks.put("s01", "2a374729e0f2570c67adc438beacab0b6d54ec0397a26c0fc66d7e41ca10b332");
        blocks.put("s02", "5787105d1ff17a0454f82c3b59208733a4740963004b20d29a7034307316e4a8");
        blocks.put("s03", "700736d7eabe8870a32d560cbe86ab20047b65b9d4acb683c9e926581fbafb89");
        blocks.put("s04", "26e334170596cc05c357a5c2dc85f1807e75e374a836854853cd81efa7cbafe3");
        blocks.put("s05", "d116fb8099f205d7fdb2c39534a01406a800d091887dbcddfdf1fc8b97f0527e");
        BLOCKS = Collections.unmodifiableMap(blocks);
    }

    private TapRootManifest() {}
}
