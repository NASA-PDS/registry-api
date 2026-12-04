# Terraform scripts for Registry-API

## Requirements

Install Terraform:

    brew install terraform


## Interfaces of the registry API

To run, the registry API needs to be interfaced with external components which are not deployed with the terraform scripts here:

- a **VPC** shared with the OpenSearch service
- **subnets**
- an EC2 **load balancer** and a **listener**
- a **security group** for the ECS cluster authorizing inbound rules from the load - - balancer on port 80. Outbound to anywhere.
- an **ECR repository** containing the registry-api Docker image. The repository and image are managed outside this Terraform configuration and must be created and populated before deployment. Set `registry_api_docker_image` in `terraform.tfvars` to the full image URI.
- an **Opensearch** service containing indices registry, registry-refs, possibly prefixed per discipline, e.g. atm-registry, atm-registry-refs, geo-registry,...


These interfaces are going to be used a arguments of the terraform scripts.


## Migrate existing Terraform state

The ECR repository and pull-through-cache resources are no longer managed by this configuration. For an existing environment, do not apply this configuration until the replacement ECR repository has been created and verified, the image referenced by `registry_api_docker_image` is present there, and any images that must be retained have been copied and verified.

Initialize Terraform against the same backend and workspace used by the environment, then back up its state:

```
terraform init -backend-config=backend-config.tfvars
terraform state pull > registry-api-pre-ecr-migration.tfstate
```

Keep the state backup secure and out of version control. Check the addresses in the state with `terraform state list`, then remove the retired resources from state. This forgets the resources without deleting them from AWS:

```
terraform state rm \
  'aws_ecr_repository.ghcr_registry_api' \
  'aws_ecr_pull_through_cache_rule.ghcr'
```

For each credentials resource present in `terraform state list`, remove its instance as well (the resources use `count`):

```
terraform state rm 'aws_secretsmanager_secret.github_ecr_credentials[0]'
terraform state rm 'aws_secretsmanager_secret_version.github_ecr_credentials[0]'
```

Run `terraform plan` and confirm it does not propose destroying resources that should be retained before applying. The resources removed from state remain in AWS and are no longer managed by this configuration; clean them up separately only after confirming the replacement image is available and any old images or cache resources are no longer needed.


## Deploy

Initialize the parameters, starting from the terraform.tfvars.example file provided.

Copy it:

    cp terraform.tfvars.example terraform.tfvars

And update the values.


Run the terraform scripts:




```
    terraform init -backend-config=backend-config.tfvars
    terraform plan
    terraform apply
```
