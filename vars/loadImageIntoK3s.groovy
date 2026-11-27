// Floci/k3s only: makes the k3s node pull the image that was just pushed to the
// registry behind Floci ECR and tags it with the name used in the manifests.
// On AWS the node pulls from ECR directly and this step is skipped.
// cfg: image (name used in the manifests), repo, tag, container, registryContainer
def call(Map cfg) {
    def k3s      = cfg.container ?: 'floci-eks-ivolve-eks'
    def registry = cfg.registryContainer ?: 'floci-ecr-registry'
    sh """
        REGIP=\$(docker inspect -f '{{.NetworkSettings.Networks.bridge.IPAddress}}' ${registry})
        SRC=\$REGIP:5000/${cfg.repo}:${cfg.tag}
        CTR="docker exec ${k3s} ctr --address /run/k3s/containerd/containerd.sock -n k8s.io"
        \$CTR images pull --plain-http \$SRC
        \$CTR images tag --force \$SRC ${cfg.image}
    """
}
