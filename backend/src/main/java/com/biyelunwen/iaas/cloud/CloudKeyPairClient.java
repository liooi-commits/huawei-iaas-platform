package com.biyelunwen.iaas.cloud;

import java.util.List;

public interface CloudKeyPairClient {

    void registerPublicKey(String cloudKeypairName, String publicKey);

    void deleteKeyPair(String cloudKeypairName);

    default List<CloudKeyPairSnapshot> listCloudKeyPairs() {
        return List.of();
    }

    record CloudKeyPairSnapshot(
            String cloudKeypairName,
            String algorithm,
            String publicKey,
            String fingerprint
    ) {
    }
}
