import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import qupath.lib.analysis.features.ObjectMeasurements
import qupath.lib.gui.QuPathGUI
import qupath.lib.images.ImageData
import qupath.lib.images.servers.ImageChannel
import qupath.lib.images.servers.ImageServerMetadata
import qupath.lib.images.servers.WrappedBufferedImageServer
import qupath.lib.images.writers.ome.OMEPyramidWriter
import qupath.lib.images.servers.ImageServers
import qupath.lib.objects.PathObjects
import qupath.lib.objects.classes.PathClass
import qupath.lib.regions.ImagePlane
import qupath.lib.roi.ROIs
import qupath.lib.scripting.QP
import javafx.application.Platform

// Create a predictable fluorescence workflow example in an empty QuPath project.
def project = QP.getProject()
if (project == null || !project.getImageList().isEmpty()) {
    throw new IllegalStateException('Create and open a new, empty QuPath project for the example.')
}
def root = project.getPath().getParent()
def configScript = root.resolve('scripts/ichnos/ProjectConfig.groovy')
if (!Files.isRegularFile(configScript)) {
    throw new IllegalStateException('Copy the ICHNOS scripts folder into your empty QuPath project first.')
}
def shell = new GroovyShell(this.class.classLoader)
def projectConfig = shell.evaluate(configScript.toFile())
def imageFile = root.resolve('ICHNOS synthetic example.ome.tif')
if (projectConfig.find(project) != null || Files.exists(imageFile)) {
    throw new IllegalStateException('This folder already contains ICHNOS data. Choose a new, empty project.')
}

def regions = [
    [key:'region_a', label:'Region A', x:8,  green:[0, 2, 4, 6], red:[0, 1, 4, 5]],
    [key:'region_b', label:'Region B', x:136, green:[0, 1], red:[1, 4, 5, 6, 7]]
]
def plane = ImagePlane.getDefaultPlane()
def image = new BufferedImage(256, 124, BufferedImage.TYPE_3BYTE_BGR)
def graphics = image.createGraphics()
try {
    graphics.color = new Color(12, 12, 12)
    graphics.fillRect(0, 0, image.width, image.height)
    for (def region in regions) {
        region.annotation = PathObjects.createAnnotationObject(
            ROIs.createRectangleROI(region.x, 12, 112, 100, plane)
        )
        region.annotation.setName(region.label)
        for (int i = 0; i < 8; i++) {
            int x = region.x + 17 + (i % 4) * 26
            int y = i < 4 ? 40 : 84
            int red = i in region.red ? 210 : 24
            int green = i in region.green ? 190 : 20
            graphics.color = new Color(red, green, 36)
            graphics.fillOval(x - 10, y - 10, 20, 20)
            graphics.color = new Color(red, green, 225)
            graphics.fillOval(x - 7, y - 7, 14, 14)
            def cell = PathObjects.createCellObject(
                ROIs.createEllipseROI(x - 9, y - 9, 18, 18, plane),
                ROIs.createEllipseROI(x - 6, y - 6, 12, 12, plane),
                PathClass.fromString('DAPI_QC_review'), null
            )
            region.annotation.addChildObject(cell)
        }
    }
} finally {
    graphics.dispose()
}
def channels = [
    ImageChannel.getInstance('Red', 0xff0000),
    ImageChannel.getInstance('Green', 0x00ff00),
    ImageChannel.getInstance('Blue', 0x0000ff)
]
new WrappedBufferedImageServer('ICHNOS synthetic example', image, channels).withCloseable { source ->
    source.setMetadata(new ImageServerMetadata.Builder(source.getMetadata())
        .channels(channels)
        .rgb(false)
        .pixelSizeMicrons(0.5, 0.5)
        .build())
    new OMEPyramidWriter.Builder(source)
        .channelsPlanar()
        .downsamples(1d)
        .build()
        .writeSeries(imageFile.toString())
}

def server = ImageServers.buildServer(imageFile.toUri())
try {
    def entry = project.addImage(server.getBuilder())
    entry.setImageName('ICHNOS synthetic example')
    entry.putMetadataValue('SubjectID', 'Synthetic example')
    def imageData = new ImageData(server, ImageData.ImageType.FLUORESCENCE)

    imageData.getHierarchy().addObjects(regions.collect { it.annotation })
    for (def cell in imageData.getHierarchy().getCellObjects()) {
        ObjectMeasurements.addShapeMeasurements(
            cell, server.getPixelCalibration(), ObjectMeasurements.ShapeFeatures.values()
        )
        ObjectMeasurements.addIntensityMeasurements(
            server, cell, 1d, ObjectMeasurements.Measurements.values().toList(),
            ObjectMeasurements.Compartments.values().toList()
        )
    }
    entry.saveImageData(imageData)
    project.syncChanges()

    def settings = [
        projectSetupComplete:true,
        channels:[nuclear:'Blue', markers:['Green','Red'], markerCompartments:['nucleus','cell']],
        detector:[method:'existing', model:'', pixelSize:0.5d, threshold:0.5d, cellExpansion:1d],
        dapiClassifier:[configured:true, mode:'none', intent:'none', revision:0],
        regions:regions.collect { [key:it.key, annotation:it.label, matchBy:'name', group:it.label, side:'Single'] },
        selectedImages:['Synthetic example':entry.getID()]
    ]
    def config = projectConfig.save(project, settings)
    def core = shell.evaluate(root.resolve('scripts/ichnos/AnalysisCore.groovy').toFile())
    core.configure(config)
    def profile = core.profile(config, entry)
    for (def region in config.regions) {
        def rules = core.regionProfile(profile, region.key)
        core.useClassifier(rules, 'cFos', false)
        core.useClassifier(rules, 'mCherry', false)
        rules.filters['cFos_Nucleus_Mean'] = [
            measurement:'Nucleus: Green: Mean', target:'cFos', direction:'min',
            cutoff:100d, active:true, reviewOnly:false
        ]
        rules.filters['mCherry_Cell_Mean'] = [
            measurement:'Cell: Red: Mean', target:'mCherry', direction:'min',
            cutoff:100d, active:true, reviewOnly:false
        ]
    }
    config.images[entry.getID()] = profile
    core.json(core.statePath(project, 'settings.json'), config)
} finally {
    server.close()
}

def app = QuPathGUI.getInstance()
if (app != null) Platform.runLater { app.refreshProject() }
println 'Example ready. Open ICHNOS synthetic example from the QuPath project image list.'
return null
