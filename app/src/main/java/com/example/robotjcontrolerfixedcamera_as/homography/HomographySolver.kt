package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

/**
 * Contract for computing 3x3 perspective homography matrices and projecting points and headings
 * between 2D image pixel space and metric floor coordinates.
 */
interface HomographySolver {
    fun computeHomography(
        imageCornersPx: List<Point2D>,
        floorWidthMeters: Double = HomographyCalibration.DEFAULT_FLOOR_WIDTH_METERS,
        floorHeightMeters: Double = HomographyCalibration.DEFAULT_FLOOR_HEIGHT_METERS
    ): HomographyCalibration

    fun imageToFloor(pointPx: Point2D, matrixH: DoubleArray): Point2D

    fun floorToImage(pointMeters: Point2D, inverseMatrixH: DoubleArray): Point2D

    fun transformHeading(
        centroidPx: Point2D,
        headingRadPx: Double,
        matrixH: DoubleArray
    ): Double
}
