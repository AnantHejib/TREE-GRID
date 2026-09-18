# Dataset Attribution & Sources

## 1. Urban Street Tree Trunk Dataset (Primary Domain)
- **Dataset Title**: Tree Dataset of Urban Street Classification & Trunk
- **Author / Curator**: Erick Kendric
- **Source**: Kaggle (`https://www.kaggle.com/datasets/erickendric/tree-dataset-of-urban-street-classification-trunk`)
- **Domain**: Urban street trees, trunk segmentation, species classification, and diameter estimation under complex urban street backgrounds (pavements, vehicles, street furniture, shadows, varied bark textures).
- **Trunk Detection & DBH Pipeline**: Used to train and validate YOLO11s-seg models for trunk contour segmentation and DBH estimation using the cylinder perspective model:
  $$DBH = \frac{2 \cdot Z \cdot \sin(\alpha)}{1 - \sin(\alpha)}$$
  where $\alpha = \arctan\left(\frac{w_{px}}{2 \cdot f_x}\right)$ and $Z$ is real-time LiDAR distance.

## 2. Rubber Tree Trunk Segmentation Dataset (Baseline Geometry)
- **Dataset Title**: Rubber Tree Trunk Segmentation Dataset for Boundary Knowledge Distillation
- **Authors**: Haoran Zhao and Xirui Zhang
- **Source**: Mendeley Data, version 1, 2026. DOI: `https://doi.org/10.17632/n2g72z9k9z.1`
- **License**: Creative Commons Attribution 4.0 International (CC BY 4.0).
- **Scale**: 7,000 training images + 1,500 validation images with polygon trunk segmentations.
